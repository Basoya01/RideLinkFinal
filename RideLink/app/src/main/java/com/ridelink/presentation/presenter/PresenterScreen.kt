package com.ridelink.presentation.presenter

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.android.libraries.navigation.NavigationFragment
import com.ridelink.R
import com.ridelink.core.common.DirectLinkPermissions
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.model.DirectLinkClientState
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.NavigationStatus
import com.ridelink.core.model.TrustedPeer
import com.ridelink.core.security.PairingValidation
import com.ridelink.presentation.components.DiagnosticsSheet
import com.ridelink.presentation.components.InstrumentDivider
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles

@Composable
fun PresenterScreen(
    vm: PresenterViewModel,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val activity = context as? AppCompatActivity
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    val navState by vm.navigationState.collectAsStateWithLifecycle()
    val mirrorState by vm.mirrorState.collectAsStateWithLifecycle()
    val trustedPeers by vm.trustedPeers.collectAsStateWithLifecycle()
    val wirelessReadiness by vm.wirelessReadiness.collectAsStateWithLifecycle()
    val identityInfo by vm.identityInfo.collectAsStateWithLifecycle()
    val searchQuery by vm.searchQuery.collectAsStateWithLifecycle()
    val isSearching by vm.isSearching.collectAsStateWithLifecycle()
    val predictions by vm.predictions.collectAsStateWithLifecycle()
    val searchError by vm.searchError.collectAsStateWithLifecycle()
    val pairingError by vm.pairingError.collectAsStateWithLifecycle()
    val navigationStoppedNotice by vm.navigationStoppedNotice.collectAsStateWithLifecycle()
    val directLinkState by vm.directLinkState.collectAsStateWithLifecycle()

    var showConnectSheet by remember { mutableStateOf(false) }
    var showDiagnosticsSheet by remember { mutableStateOf(false) }
    var showExitNavDialog by remember { mutableStateOf(false) }
    var showPermissionsDialog by remember { mutableStateOf(false) }
    var pendingOpenConnectSheet by remember { mutableStateOf(false) }
    var pendingSavedPeerToConnect by remember { mutableStateOf<TrustedPeer?>(null) }
    var directPermissionDenied by remember { mutableStateOf(false) }
    var hasDirectClientPermissions by remember {
        mutableStateOf(
            DirectLinkPermissions.hasAllPermissions(context, DirectLinkPermissions.requiredClientPermissions())
        )
    }
    var hasOverlayPermission by remember { mutableStateOf(Settings.canDrawOverlays(context)) }
    var hasBatteryExemption by remember { mutableStateOf(isBatteryOptimizationIgnored(context)) }

    val isDarkTheme = RideLinkColors.IsDark
    val hasAllMirrorPermissions = hasOverlayPermission && hasBatteryExemption

    val refreshMirrorPermissions = {
        hasOverlayPermission = Settings.canDrawOverlays(context)
        hasBatteryExemption = isBatteryOptimizationIgnored(context)
    }

    // Re-check Overlay and Battery Optimization permissions whenever returning from Android Settings
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                refreshMirrorPermissions()
                if (activity != null &&
                    (ContextCompat.checkSelfPermission(
                        context,
                        Manifest.permission.ACCESS_FINE_LOCATION
                    ) == PackageManager.PERMISSION_GRANTED ||
                        ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.ACCESS_COARSE_LOCATION
                        ) == PackageManager.PERMISSION_GRANTED)
                ) {
                    vm.initializeNavigation(activity)
                }
                if (hasOverlayPermission && hasBatteryExemption) {
                    showPermissionsDialog = false
                    if (pendingOpenConnectSheet) {
                        pendingOpenConnectSheet = false
                        showConnectSheet = true
                    }
                }
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
        }
    }

    val openConnectDisplay = {
        refreshMirrorPermissions()
        if (hasOverlayPermission && hasBatteryExemption) {
            pendingOpenConnectSheet = false
            showConnectSheet = true
        } else {
            pendingOpenConnectSheet = true
            showPermissionsDialog = true
        }
    }

    val requirePermissionsForAction: (() -> Unit) -> Unit = { action ->
        refreshMirrorPermissions()
        if (hasOverlayPermission && hasBatteryExemption) {
            action()
        } else {
            showConnectSheet = false
            pendingOpenConnectSheet = true
            showPermissionsDialog = true
        }
    }

    val handleExitPresenter = {
        if (navState.status == NavigationStatus.NAVIGATING) {
            showExitNavDialog = true
        } else {
            vm.stopNavigation()
            vm.disconnectDisplay()
            onBack()
        }
    }

    // Back precedence: Diagnostics -> Permissions -> Exit dialog -> Search suggestions -> Home
    BackHandler(enabled = !showConnectSheet) {
        when {
            showDiagnosticsSheet -> showDiagnosticsSheet = false
            showPermissionsDialog -> {
                showPermissionsDialog = false
                pendingOpenConnectSheet = false
            }
            showExitNavDialog -> showExitNavDialog = false
            predictions.isNotEmpty() -> vm.onSearchQueryChanged("")
            else -> handleExitPresenter()
        }
    }

    val directClientPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val allGranted = results.values.all { it }
        hasDirectClientPermissions = allGranted
        if (allGranted) {
            directPermissionDenied = false
            val savedPeer = pendingSavedPeerToConnect
            pendingSavedPeerToConnect = null
            if (savedPeer != null) {
                vm.connectToSavedPeer(savedPeer)
            } else {
                vm.startDirectLinkScan()
            }
        } else {
            pendingSavedPeerToConnect = null
            directPermissionDenied = true
        }
    }

    // Auto-dismiss connect sheet only on a fresh transition into approval or connected state
    var prevMirrorState by remember { mutableStateOf(mirrorState.state) }
    LaunchedEffect(mirrorState.state) {
        val wasLive = prevMirrorState == MirrorSessionState.CONNECTED_IDLE ||
            prevMirrorState == MirrorSessionState.STREAMING
        val becameConnectedOrApproval = mirrorState.state == MirrorSessionState.AWAITING_APPROVAL ||
            (!wasLive && (mirrorState.state == MirrorSessionState.CONNECTED_IDLE ||
                mirrorState.state == MirrorSessionState.STREAMING))
        if (showConnectSheet && becameConnectedOrApproval) {
            showConnectSheet = false
        }
        prevMirrorState = mirrorState.state
    }

    val permissionsToRequest = remember {
        buildList {
            add(Manifest.permission.ACCESS_FINE_LOCATION)
            add(Manifest.permission.ACCESS_COARSE_LOCATION)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }.toTypedArray()
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val fineGranted = results[Manifest.permission.ACCESS_FINE_LOCATION] == true
        val coarseGranted = results[Manifest.permission.ACCESS_COARSE_LOCATION] == true
        if ((fineGranted || coarseGranted) && activity != null) {
            vm.initializeNavigation(activity)
        } else {
            vm.onLocationPermissionDenied()
        }
    }

    // Automatically arm Offscreen VirtualDisplay once connected and both required permissions are granted
    LaunchedEffect(
        mirrorState.state,
        mirrorState.isProjectionArmed,
        hasAllMirrorPermissions
    ) {
        if (mirrorState.state == MirrorSessionState.CONNECTED_IDLE && !mirrorState.isProjectionArmed) {
            if (hasAllMirrorPermissions) {
                showPermissionsDialog = false
                vm.armOffscreenDisplay(isDarkTheme)
            } else {
                showPermissionsDialog = true
            }
        }
    }

    LaunchedEffect(Unit) {
        val hasLocation = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.ACCESS_FINE_LOCATION
        ) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ) == PackageManager.PERMISSION_GRANTED
        if (hasLocation && activity != null) {
            vm.initializeNavigation(activity)
        } else {
            permissionLauncher.launch(permissionsToRequest)
        }
    }

    // Keep Presenter screen awake while actively viewing turn-by-turn navigation
    DisposableEffect(navState.status) {
        if (navState.status == NavigationStatus.NAVIGATING) {
            activity?.window?.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
        onDispose {
            activity?.window?.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    DisposableEffect(showConnectSheet) {
        if (showConnectSheet) {
            vm.refreshWirelessRadios()
            val perms = DirectLinkPermissions.requiredClientPermissions()
            val granted = DirectLinkPermissions.hasAllPermissions(context, perms)
            hasDirectClientPermissions = granted
            val alreadyLive = mirrorState.state == MirrorSessionState.CONNECTED_IDLE ||
                mirrorState.state == MirrorSessionState.STREAMING
            if (granted && !alreadyLive) {
                vm.startDirectLinkScan()
            }
        } else {
            vm.stopDirectLinkScan()
        }
        onDispose { vm.stopDirectLinkScan() }
    }

    val isNavigating = navState.status == NavigationStatus.NAVIGATING

    LaunchedEffect(isDarkTheme) {
        vm.setDarkTheme(isDarkTheme)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RideLinkColors.Background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            // 1. Live Google NavigationFragment map layer (strictly bounded inside safe system-bar insets)
            if (activity != null) {
                NavigationMapHost(
                    activity = activity,
                    isNavigating = isNavigating,
                    onFragmentReady = vm::attachNavigationFragment,
                    onFragmentDisposed = vm::detachNavigationFragment,
                    modifier = Modifier.fillMaxSize()
                )
            }

            // 2. Matte Recenter Button (planning mode only; during active guidance Navigation SDK renders its own)
            if (!isNavigating) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(RideLinkSpacing.Lg),
                    shape = RoundedCornerShape(8.dp),
                    color = RideLinkColors.SurfaceOverlay,
                    border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
                ) {
                    IconButton(
                        onClick = vm::recenterMap,
                        modifier = Modifier.size(44.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.MyLocation,
                            contentDescription = stringResource(R.string.cd_recenter_map),
                            tint = RideLinkColors.TextPrimary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }

                // 3. Top Search Console (hidden during guidance so Navigation SDK's turn card stays clean)
                Column(
                    modifier = Modifier
                        .align(Alignment.TopCenter)
                        .fillMaxWidth()
                        .padding(horizontal = RideLinkSpacing.Md, vertical = RideLinkSpacing.Sm)
                ) {
                    PresenterSearchBar(
                        query = searchQuery,
                        isSearching = isSearching,
                        predictions = predictions,
                        searchError = searchError,
                        onBack = handleExitPresenter,
                        onQueryChange = vm::onSearchQueryChanged,
                        onSelectPrediction = { item ->
                            vm.onSelectPrediction(item)
                            focusManager.clearFocus()
                            keyboardController?.hide()
                        },
                        onRetrySearch = vm::retrySearch,
                        onDismissError = vm::dismissSearchError
                    )
                }
            }
        }

        // 4. Docked Bottom Instrument Control Deck — sits cleanly below Navigation SDK's ETA card and above system nav bar
        InstrumentDivider()
        PresenterControlDeck(
            navState = navState,
            mirrorState = mirrorState,
            showNavigationStoppedNotice = navigationStoppedNotice,
            onOpenConnectSheet = openConnectDisplay,
            onRequestCaptureConsent = openConnectDisplay,
            onStartNavigation = vm::startNavigation,
            onStopNavigation = vm::stopNavigation,
            onOpenDiagnostics = { showDiagnosticsSheet = true },
            onDismissNavError = vm::dismissNavigationError,
            onDismissMirrorError = vm::dismissMirrorError,
            onDismissMirrorNotice = vm::dismissMirrorNotice,
            onDismissStoppedNotice = vm::dismissNavigationStoppedNotice,
            modifier = Modifier
                .fillMaxWidth()
                .background(RideLinkColors.Background)
                .padding(
                    horizontal = RideLinkSpacing.Md,
                    vertical = if (isNavigating) RideLinkSpacing.Sm else RideLinkSpacing.Md
                )
        )
    }

    if (showConnectSheet) {
        val directDeniedMsg = if (directPermissionDenied) {
            stringResource(R.string.direct_link_permissions_required)
        } else {
            null
        }
        ConnectDisplaySheet(
            identityInfo = identityInfo,
            trustedPeers = trustedPeers,
            wirelessReadiness = wirelessReadiness,
            directLinkState = directLinkState,
            hasDirectPermissions = hasDirectClientPermissions,
            mirrorState = mirrorState,
            pairingErrorMessage = directDeniedMsg ?: pairingError?.userMessage,
            onToggleDirectScan = {
                requirePermissionsForAction {
                    if (directLinkState.state == DirectLinkClientState.SCANNING) {
                        vm.stopDirectLinkScan()
                    } else {
                        val perms = DirectLinkPermissions.requiredClientPermissions()
                        if (DirectLinkPermissions.hasAllPermissions(context, perms)) {
                            hasDirectClientPermissions = true
                            directPermissionDenied = false
                            vm.startDirectLinkScan()
                        } else {
                            directClientPermissionLauncher.launch(perms)
                        }
                    }
                }
            },
            onConnectDirectCluster = { cluster ->
                requirePermissionsForAction {
                    vm.connectViaDirectLink(cluster)
                }
            },
            onConnectSavedPeer = { peer ->
                requirePermissionsForAction {
                    val perms = DirectLinkPermissions.requiredClientPermissions()
                    if (DirectLinkPermissions.hasAllPermissions(context, perms)) {
                        hasDirectClientPermissions = true
                        directPermissionDenied = false
                        vm.connectToSavedPeer(peer)
                    } else {
                        pendingSavedPeerToConnect = peer
                        directClientPermissionLauncher.launch(perms)
                    }
                }
            },
            onForgetPeer = vm::forgetPeer,
            onDisconnect = {
                vm.disconnectDisplay()
                showConnectSheet = false
            },
            onDismissError = {
                directPermissionDenied = false
                vm.dismissPairingError()
                vm.dismissMirrorError()
            },
            onDismiss = { showConnectSheet = false }
        )
    }

    if (showDiagnosticsSheet) {
        DiagnosticsSheet(
            identityInfo = identityInfo,
            mirrorState = mirrorState,
            isReceiver = false,
            onDismiss = { showDiagnosticsSheet = false }
        )
    }

    // Mutual Cert ID Visual Verification Dialog while Viewer displays "Approve & Trust"
    if (mirrorState.state == MirrorSessionState.AWAITING_APPROVAL) {
        val clusterName = mirrorState.peerLabel ?: stringResource(R.string.viewer_fallback)
        val clusterCertId = mirrorState.peerFingerprint?.let(PairingValidation::formatShortFingerprint)
        AlertDialog(
            onDismissRequest = {},
            containerColor = RideLinkColors.SurfaceInstrument,
            titleContentColor = RideLinkColors.TextPrimary,
            textContentColor = RideLinkColors.TextSecondary,
            shape = RoundedCornerShape(12.dp),
            title = { Text(stringResource(R.string.confirm_on_cluster_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Sm)) {
                    Text(text = stringResource(R.string.confirm_on_cluster_message, clusterName))
                    val ownId = identityInfo?.shortFingerprint
                    if (ownId != null) {
                        Text(
                            text = stringResource(R.string.presenter_cert_id_format, ownId),
                            style = RideLinkTextStyles.MonoTechnical,
                            color = RideLinkColors.TextPrimary
                        )
                    }
                    if (clusterCertId != null) {
                        Text(
                            text = stringResource(R.string.cluster_cert_id_format, clusterCertId),
                            style = RideLinkTextStyles.MonoTechnical,
                            color = RideLinkColors.TextSecondary
                        )
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                OutlinedButton(
                    onClick = vm::disconnectDisplay,
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
                ) {
                    Text(
                        text = stringResource(R.string.action_cancel),
                        color = RideLinkColors.TextPrimary
                    )
                }
            }
        )
    }

    if (showPermissionsDialog) {
        MirrorPermissionsDialog(
            hasOverlayPermission = hasOverlayPermission,
            hasBatteryExemption = hasBatteryExemption,
            onRequestOverlay = { openOverlayPermissionSettings(context) },
            onRequestBattery = { openBatteryOptimizationSettings(context) },
            onDismiss = {
                showPermissionsDialog = false
                pendingOpenConnectSheet = false
            }
        )
    }

    if (showExitNavDialog) {
        AlertDialog(
            onDismissRequest = { showExitNavDialog = false },
            containerColor = RideLinkColors.SurfaceInstrument,
            titleContentColor = RideLinkColors.TextPrimary,
            textContentColor = RideLinkColors.TextSecondary,
            shape = RoundedCornerShape(12.dp),
            title = { Text(stringResource(R.string.stop_active_nav_title)) },
            text = { Text(stringResource(R.string.stop_active_nav_message)) },
            confirmButton = {
                Button(
                    onClick = {
                        showExitNavDialog = false
                        vm.stopNavigation()
                        vm.disconnectDisplay()
                        onBack()
                    },
                    shape = RoundedCornerShape(8.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.StatusRed,
                        contentColor = RideLinkColors.OnAccent
                    )
                ) {
                    Text(stringResource(R.string.stop_and_exit))
                }
            },
            dismissButton = {
                OutlinedButton(
                    onClick = { showExitNavDialog = false },
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
                ) {
                    Text(
                        text = stringResource(R.string.keep_navigating),
                        color = RideLinkColors.TextPrimary
                    )
                }
            }
        )
    }
}

@Composable
private fun MirrorPermissionsDialog(
    hasOverlayPermission: Boolean,
    hasBatteryExemption: Boolean,
    onRequestOverlay: () -> Unit,
    onRequestBattery: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = RideLinkColors.SurfaceInstrument,
        titleContentColor = RideLinkColors.TextPrimary,
        textContentColor = RideLinkColors.TextSecondary,
        shape = RoundedCornerShape(12.dp),
        title = { Text(stringResource(R.string.mirror_permissions_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Md)) {
                Text(
                    text = stringResource(R.string.mirror_permissions_subtitle),
                    style = MaterialTheme.typography.bodySmall,
                    color = RideLinkColors.TextSecondary
                )

                PermissionRequirementRow(
                    title = stringResource(R.string.perm_overlay_title),
                    description = stringResource(R.string.perm_overlay_desc),
                    granted = hasOverlayPermission,
                    onAllow = onRequestOverlay
                )

                PermissionRequirementRow(
                    title = stringResource(R.string.perm_battery_title),
                    description = stringResource(R.string.perm_battery_desc),
                    granted = hasBatteryExemption,
                    onAllow = onRequestBattery
                )
            }
        },
        confirmButton = {},
        dismissButton = {
            OutlinedButton(
                onClick = onDismiss,
                shape = RoundedCornerShape(8.dp),
                border = BorderStroke(1.dp, RideLinkColors.BorderStrong)
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    color = RideLinkColors.TextPrimary
                )
            }
        }
    )
}

@Composable
private fun PermissionRequirementRow(
    title: String,
    description: String,
    granted: Boolean,
    onAllow: () -> Unit
) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = RideLinkColors.SurfaceElevated,
        border = BorderStroke(
            1.dp,
            if (granted) RideLinkColors.StatusGreen.copy(alpha = 0.5f) else RideLinkColors.BorderHairline
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(RideLinkSpacing.Md),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(RideLinkSpacing.Md)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleSmall,
                    color = RideLinkColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = description,
                    style = MaterialTheme.typography.bodySmall,
                    color = RideLinkColors.TextSecondary
                )
            }

            if (granted) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CheckCircle,
                        contentDescription = stringResource(R.string.perm_granted),
                        tint = RideLinkColors.StatusGreen,
                        modifier = Modifier.size(18.dp)
                    )
                    Text(
                        text = stringResource(R.string.perm_granted),
                        style = MaterialTheme.typography.labelMedium,
                        color = RideLinkColors.StatusGreen
                    )
                }
            } else {
                Button(
                    onClick = onAllow,
                    modifier = Modifier.height(34.dp),
                    shape = RoundedCornerShape(6.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = RideLinkColors.AccentCobalt,
                        contentColor = RideLinkColors.OnAccent
                    ),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp)
                ) {
                    Text(
                        text = stringResource(R.string.perm_allow),
                        style = MaterialTheme.typography.labelMedium
                    )
                }
            }
        }
    }
}

private fun isBatteryOptimizationIgnored(context: Context): Boolean {
    val pm = context.getSystemService(PowerManager::class.java)
    return pm?.isIgnoringBatteryOptimizations(context.packageName) == true
}

private fun openOverlayPermissionSettings(context: Context) {
    val intent = Intent(
        Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
        "package:${context.packageName}".toUri()
    )
    try {
        context.startActivity(intent)
    } catch (_: RuntimeException) {
        openAppDetailsSettings(context)
    }
}

@SuppressLint("BatteryLife")
private fun openBatteryOptimizationSettings(context: Context) {
    val directIntent = Intent(
        Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
        "package:${context.packageName}".toUri()
    )
    try {
        context.startActivity(directIntent)
    } catch (_: RuntimeException) {
        try {
            context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: RuntimeException) {
            openAppDetailsSettings(context)
        }
    }
}

private fun openAppDetailsSettings(context: Context) {
    try {
        context.startActivity(
            Intent(
                Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                "package:${context.packageName}".toUri()
            )
        )
    } catch (_: RuntimeException) {
        // Ignore if device lacks a settings activity handler.
    }
}

/**
 * FrameLayout host that bridges Android View `requestLayout()` calls back into an explicit
 * measure + layout pass inside Jetpack Compose `AndroidView`.
 *
 * Key invariant: if a child view inside Google's `NavigationView` (such as the top turn banner
 * or bottom ETA card) triggers `requestLayout()` synchronously during a layout pass, we flag
 * `pendingRelayoutDuringPass` and schedule a follow-up vsync pass (bounded to prevent loops)
 * instead of silently leaving `isLayoutRequested == true` stuck.
 */
private class ComposeFriendlyFragmentContainer(context: Context) : FrameLayout(context) {
    private var relayoutPosted = false
    private var isRelayingOut = false
    private var pendingRelayoutDuringPass = false
    private var consecutiveReentrantPasses = 0

    private val relayoutRunnable = Runnable {
        relayoutPosted = false
        performRelayoutPass()
    }

    private fun performRelayoutPass() {
        if (!isAttachedToWindow || width <= 0 || height <= 0) {
            RideLinkLogger.d(
                "NavContainer",
                "Deferred relayout: attached=$isAttachedToWindow size=${width}x$height"
            )
            return
        }
        isRelayingOut = true
        pendingRelayoutDuringPass = false
        try {
            measure(
                MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY)
            )
            layout(left, top, right, bottom)
        } finally {
            isRelayingOut = false
            val needsFollowUp = pendingRelayoutDuringPass || isLayoutRequested
            pendingRelayoutDuringPass = false
            if (needsFollowUp && consecutiveReentrantPasses < MAX_REENTRANT_LAYOUT_PASSES) {
                consecutiveReentrantPasses++
                scheduleRelayout(fromReentrant = true)
            } else {
                consecutiveReentrantPasses = 0
            }
        }
    }

    private fun scheduleRelayout(fromReentrant: Boolean) {
        if (!fromReentrant) {
            consecutiveReentrantPasses = 0
        }
        if (!isAttachedToWindow) return
        if (isRelayingOut) {
            pendingRelayoutDuringPass = true
            return
        }
        if (!relayoutPosted) {
            relayoutPosted = true
            postOnAnimation(relayoutRunnable)
        }
    }

    override fun requestLayout() {
        super.requestLayout()
        scheduleRelayout(fromReentrant = false)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        RideLinkLogger.d(
            "NavContainer",
            "onAttachedToWindow size=${width}x$height layoutRequested=$isLayoutRequested"
        )
        if (width > 0 && height > 0) {
            scheduleRelayout(fromReentrant = false)
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        RideLinkLogger.d(
            "NavContainer",
            "onSizeChanged ${oldw}x$oldh -> ${w}x$h"
        )
        if (w > 0 && h > 0) {
            scheduleRelayout(fromReentrant = false)
        }
    }

    override fun onDetachedFromWindow() {
        removeCallbacks(relayoutRunnable)
        relayoutPosted = false
        isRelayingOut = false
        pendingRelayoutDuringPass = false
        consecutiveReentrantPasses = 0
        super.onDetachedFromWindow()
    }

    companion object {
        private const val MAX_REENTRANT_LAYOUT_PASSES = 3
    }
}

/**
 * Mounts [NavigationFragment] once without re-running fragment manager lookups
 * on every Compose recomposition, waiting for window attachment before committing the
 * fragment transaction and keeping overlay layout passes live during navigation.
 */
@Composable
private fun NavigationMapHost(
    activity: AppCompatActivity,
    isNavigating: Boolean,
    onFragmentReady: (NavigationFragment) -> Unit,
    onFragmentDisposed: () -> Unit,
    modifier: Modifier = Modifier
) {
    var mountedFragment by remember { mutableStateOf<NavigationFragment?>(null) }
    var mountScheduled by remember { mutableStateOf(false) }

    DisposableEffect(activity) {
        onDispose {
            mountedFragment = null
            mountScheduled = false
            onFragmentDisposed()
            val fm = activity.supportFragmentManager
            if (!fm.isDestroyed) {
                fm.findFragmentById(R.id.navigation_fragment_container)?.let { existing ->
                    val tx = fm.beginTransaction().remove(existing)
                    if (!fm.isStateSaved) {
                        tx.commitNowAllowingStateLoss()
                    } else {
                        tx.commitAllowingStateLoss()
                    }
                }
            }
        }
    }

    fun mountFragmentIfNeeded(container: FrameLayout) {
        if (mountedFragment != null) return
        val fm = activity.supportFragmentManager
        if (fm.isDestroyed || !container.isAttachedToWindow) return

        val existing = fm.findFragmentById(R.id.navigation_fragment_container) as? NavigationFragment
        val fragment = existing ?: NavigationFragment.newInstance().also { created ->
            RideLinkLogger.d(
                "NavHost",
                "Committing new NavigationFragment into container size=${container.width}x${container.height}"
            )
            fm.beginTransaction()
                .replace(R.id.navigation_fragment_container, created)
                .commitNowAllowingStateLoss()
        }
        mountedFragment = fragment
        mountScheduled = false
        onFragmentReady(fragment)
    }

    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            ComposeFriendlyFragmentContainer(ctx).apply {
                id = R.id.navigation_fragment_container
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                // Parent Compose Column already applies systemBars + displayCutout padding;
                // consume them cleanly so NavigationView never double-pads its top banner or ETA card.
                ViewCompat.setOnApplyWindowInsetsListener(this) { _, _ ->
                    WindowInsetsCompat.CONSUMED
                }
            }
        },
        update = { container ->
            if (mountedFragment == null && !mountScheduled) {
                if (container.isAttachedToWindow) {
                    mountFragmentIfNeeded(container)
                } else {
                    mountScheduled = true
                    container.addOnAttachStateChangeListener(
                        object : android.view.View.OnAttachStateChangeListener {
                            override fun onViewAttachedToWindow(v: android.view.View) {
                                v.removeOnAttachStateChangeListener(this)
                                mountFragmentIfNeeded(container)
                            }

                            override fun onViewDetachedFromWindow(v: android.view.View) {
                                v.removeOnAttachStateChangeListener(this)
                                mountScheduled = false
                            }
                        }
                    )
                }
            }
            if (isNavigating || container.isAttachedToWindow) {
                container.requestLayout()
            }
        }
    )
}
