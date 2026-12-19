package com.ridelink.presentation.components

import android.os.SystemClock
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.model.MirrorSessionState
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.core.security.KeystoreIdentityManager
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles
import com.ridelink.presentation.theme.RideLinkTheme
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.util.Locale

@Composable
fun StatusIndicatorDot(
    color: Color,
    modifier: Modifier = Modifier,
    size: Dp = 8.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(color)
    )
}

@Composable
fun SectionLabel(
    text: String,
    modifier: Modifier = Modifier
) {
    Text(
        text = text,
        style = RideLinkTextStyles.SectionHeader,
        color = RideLinkColors.TextMuted,
        modifier = modifier
    )
}

@Composable
fun InstrumentDivider(modifier: Modifier = Modifier) {
    HorizontalDivider(
        modifier = modifier,
        thickness = 1.dp,
        color = RideLinkColors.BorderHairline
    )
}

/**
 * Compact matte fault banner with a precision left stripe, optional Retry CTA, and dismiss control.
 */
@Composable
fun ActionableErrorBanner(
    message: String,
    modifier: Modifier = Modifier,
    isWarning: Boolean = false,
    onRetry: (() -> Unit)? = null,
    onDismiss: (() -> Unit)? = null
) {
    val accent = if (isWarning) RideLinkColors.AccentAmber else RideLinkColors.StatusRed
    val container = if (isWarning) RideLinkColors.StatusAmberSurface else RideLinkColors.StatusRedSurface

    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = container,
        border = BorderStroke(1.dp, accent.copy(alpha = 0.4f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(accent)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = RideLinkColors.TextPrimary,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = RideLinkSpacing.Md, vertical = 10.dp)
            )
            if (onRetry != null) {
                TextButton(onClick = onRetry) {
                    Text(
                        text = stringResource(R.string.action_retry),
                        style = MaterialTheme.typography.labelMedium,
                        color = accent
                    )
                }
            }
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = RideLinkColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Calm informational status banner (e.g. "Navigation has been stopped.") with a cobalt accent stripe.
 */
@Composable
fun InfoNoticeBanner(
    message: String,
    modifier: Modifier = Modifier,
    onDismiss: (() -> Unit)? = null
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(8.dp),
        color = RideLinkColors.SurfaceElevated,
        border = BorderStroke(1.dp, RideLinkColors.AccentCobalt.copy(alpha = 0.45f))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Min),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight()
                    .background(RideLinkColors.AccentCobalt)
            )
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = RideLinkColors.TextPrimary,
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = RideLinkSpacing.Md, vertical = 10.dp)
            )
            if (onDismiss != null) {
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = RideLinkColors.TextSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

/**
 * Isolated 1-second session duration readout so parent screens do not recompose every second.
 */
@Composable
fun SessionDurationText(
    startedElapsedMs: Long?,
    modifier: Modifier = Modifier,
    style: TextStyle = RideLinkTextStyles.MetricValue,
    color: Color = RideLinkColors.TextPrimary
) {
    var elapsedSec by remember(startedElapsedMs) {
        val initial = startedElapsedMs?.let {
            ((SystemClock.elapsedRealtime() - it) / 1000L).coerceAtLeast(0L)
        } ?: 0L
        mutableLongStateOf(initial)
    }

    LaunchedEffect(startedElapsedMs) {
        val start = startedElapsedMs ?: return@LaunchedEffect
        while (isActive) {
            elapsedSec = ((SystemClock.elapsedRealtime() - start) / 1000L).coerceAtLeast(0L)
            delay(1_000L)
        }
    }

    val formatted = remember(elapsedSec) { formatDuration(elapsedSec) }
    Text(
        text = formatted,
        style = style,
        color = color,
        maxLines = 1,
        modifier = modifier.semantics { contentDescription = "Session duration $formatted" }
    )
}

fun formatDuration(totalSeconds: Long): String {
    val safe = totalSeconds.coerceAtLeast(0L)
    val hours = safe / 3600L
    val minutes = (safe % 3600L) / 60L
    val seconds = safe % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}

@Composable
@ReadOnlyComposable
fun mirrorStatusColor(state: MirrorSessionState, isStale: Boolean = false): Color = when {
    state == MirrorSessionState.STREAMING && isStale -> RideLinkColors.AccentAmber
    state == MirrorSessionState.STREAMING -> RideLinkColors.StatusGreen
    state == MirrorSessionState.CONNECTED_IDLE -> RideLinkColors.StatusGreen
    state == MirrorSessionState.RECOVERING ||
        state == MirrorSessionState.PAIRING ||
        state == MirrorSessionState.CONNECTING ||
        state == MirrorSessionState.AWAITING_APPROVAL -> RideLinkColors.AccentAmber
    state == MirrorSessionState.ERROR -> RideLinkColors.StatusRed
    else -> RideLinkColors.TextMuted
}

/**
 * Separate technical diagnostics sheet — keeps active mirroring screens focused and uncluttered
 * while giving engineers full mTLS & frame-pipeline telemetry on demand.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DiagnosticsSheet(
    identityInfo: KeystoreIdentityManager.IdentityInfo?,
    mirrorState: MirrorSessionUiState,
    isReceiver: Boolean,
    localEndpoint: String? = null,
    onDismiss: () -> Unit
) {
    val m = mirrorState.metrics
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
                Text(
                    text = stringResource(R.string.diagnostics_title),
                    style = MaterialTheme.typography.titleLarge,
                    color = RideLinkColors.TextPrimary
                )
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = stringResource(R.string.action_dismiss),
                        tint = RideLinkColors.TextSecondary
                    )
                }
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            SectionLabel(stringResource(R.string.diagnostics_section_identity))
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

            DiagnosticRow(
                label = stringResource(R.string.diagnostics_keystore),
                value = identityInfo?.securityLevelLabel ?: "—"
            )
            DiagnosticRow(
                label = stringResource(R.string.diagnostics_cert_id),
                value = identityInfo?.shortFingerprint ?: "—"
            )
            DiagnosticRow(
                label = stringResource(R.string.diagnostics_transport),
                value = stringResource(R.string.diagnostics_transport_value)
            )
            if (localEndpoint != null) {
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_local_endpoint),
                    value = localEndpoint
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            InstrumentDivider()
            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))

            SectionLabel(stringResource(R.string.diagnostics_section_link))
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

            DiagnosticRow(
                label = stringResource(R.string.diagnostics_state),
                value = mirrorState.state.name
            )
            DiagnosticRow(
                label = stringResource(R.string.diagnostics_peer),
                value = mirrorState.peerLabel ?: "—"
            )
            if (!isReceiver) {
                val engineLabel = if (mirrorState.isProjectionArmed) {
                    stringResource(R.string.diagnostics_engine_offscreen)
                } else {
                    "—"
                }
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_capture_engine),
                    value = engineLabel
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))
            InstrumentDivider()
            Spacer(modifier = Modifier.height(RideLinkSpacing.Md))

            SectionLabel(stringResource(R.string.diagnostics_section_telemetry))
            Spacer(modifier = Modifier.height(RideLinkSpacing.Sm))

            DiagnosticRow(
                label = stringResource(R.string.diagnostics_fps),
                value = String.format(Locale.US, "%.1f fps", m.fps)
            )
            DiagnosticRow(
                label = stringResource(R.string.diagnostics_frame_size),
                value = "${m.lastFrameBytes / 1024} KB"
            )
            DiagnosticRow(
                label = stringResource(R.string.diagnostics_total_frames),
                value = m.frameCount.toString()
            )
            if (isReceiver) {
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_p95_freshness),
                    value = "${m.p95FreshnessMs} ms"
                )
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_rejected_frames),
                    value = m.rejectedFrameCount.toString()
                )
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_corrupt_frames),
                    value = m.corruptFrameCount.toString()
                )
            } else {
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_encode_time),
                    value = "${m.encodeTimeMs} ms"
                )
                DiagnosticRow(
                    label = stringResource(R.string.diagnostics_rtt),
                    value = "${m.rttMs} ms"
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Lg))
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodySmall,
            color = RideLinkColors.TextSecondary
        )
        Text(
            text = value,
            style = RideLinkTextStyles.MonoTechnical,
            color = RideLinkColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0C0F)
@Composable
private fun ErrorBannerPreview() {
    RideLinkTheme {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            ActionableErrorBanner(
                message = "Unable to reach Google Places. Check internet connectivity.",
                onRetry = {},
                onDismiss = {}
            )
            ActionableErrorBanner(
                message = "No local Wi-Fi or hotspot detected.",
                isWarning = true,
                onDismiss = {}
            )
        }
    }
}
