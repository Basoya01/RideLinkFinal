package com.ridelink.presentation.viewer

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.model.MirrorSessionUiState
import com.ridelink.presentation.components.SessionDurationText
import com.ridelink.presentation.components.StatusIndicatorDot
import com.ridelink.presentation.components.mirrorStatusColor
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTextStyles

/**
 * Live automotive instrument cluster surface displaying aspect-safe mirrored Google Navigation
 * frames streamed from the Presenter's private offscreen VirtualDisplay.
 */
@Composable
fun ViewerActiveMirrorView(
    frame: Bitmap,
    sessionState: MirrorSessionUiState,
    onBack: () -> Unit,
    onOpenDiagnostics: () -> Unit
) {
    var hudVisible by remember { mutableStateOf(true) }
    val m = sessionState.metrics

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(RideLinkColors.Background)
            .windowInsetsPadding(WindowInsets.systemBars.union(WindowInsets.displayCutout))
    ) {
        // Minimalist Docked Top Instrument Bar: Status · Peer · Telemetry · Diagnostics
        // Docked above the mirrored viewport so it never covers Google Navigation's turn banner.
        AnimatedVisibility(
            visible = hudVisible,
            enter = expandVertically() + fadeIn(),
            exit = shrinkVertically() + fadeOut(),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = RideLinkSpacing.Md, vertical = RideLinkSpacing.Sm)
        ) {
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = RideLinkColors.SurfaceOverlay,
                border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = RideLinkSpacing.Xs, vertical = RideLinkSpacing.Xs),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    IconButton(
                        onClick = onBack,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back),
                            tint = RideLinkColors.TextPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                    }

                    StatusIndicatorDot(
                        color = mirrorStatusColor(sessionState.state, m.isStale),
                        size = 8.dp
                    )
                    Spacer(modifier = Modifier.width(RideLinkSpacing.Sm))

                    Text(
                        text = sessionState.peerLabel ?: stringResource(R.string.presenter_fallback),
                        style = MaterialTheme.typography.titleSmall,
                        color = RideLinkColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )

                    Spacer(modifier = Modifier.width(RideLinkSpacing.Sm))

                    Row(
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${m.p95FreshnessMs} ms",
                            style = RideLinkTextStyles.MetricCompact,
                            color = RideLinkColors.TextSecondary,
                            maxLines = 1,
                            softWrap = false
                        )
                        SessionDurationText(
                            startedElapsedMs = sessionState.sessionStartedElapsedMs,
                            style = RideLinkTextStyles.MetricCompact,
                            color = RideLinkColors.TextSecondary
                        )
                    }

                    IconButton(
                        onClick = onOpenDiagnostics,
                        modifier = Modifier.size(38.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Info,
                            contentDescription = stringResource(R.string.cd_diagnostics),
                            tint = RideLinkColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }
        }

        Box(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) {
                    hudVisible = !hudVisible
                }
        ) {
            val imageBitmap = remember(frame) { frame.asImageBitmap() }
            Image(
                bitmap = imageBitmap,
                contentDescription = stringResource(R.string.cd_live_mirrored_nav),
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize()
            )

            // High-contrast 1-Second Stale-Frame Safety Warning
            if (m.isStale) {
                Surface(
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .fillMaxWidth()
                        .padding(RideLinkSpacing.Lg),
                    shape = RoundedCornerShape(8.dp),
                    color = RideLinkColors.AccentAmber,
                    border = BorderStroke(1.dp, RideLinkColors.TextPrimary.copy(alpha = 0.25f))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = RideLinkSpacing.Lg, vertical = RideLinkSpacing.Md),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = RideLinkColors.OnWarning,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = stringResource(R.string.status_stream_stale, m.lastFrameAgeMs / 1000f),
                            style = RideLinkTextStyles.MetricCompact,
                            color = RideLinkColors.OnWarning
                        )
                    }
                }
            }
        }
    }
}
