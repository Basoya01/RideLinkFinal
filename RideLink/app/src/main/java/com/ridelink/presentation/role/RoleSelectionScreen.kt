package com.ridelink.presentation.role

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Navigation
import androidx.compose.material.icons.filled.Tv
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ridelink.R
import com.ridelink.core.model.AppRole
import com.ridelink.presentation.components.SectionLabel
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTheme

/**
 * Minimal automotive Home screen:
 * Immediately presents RideLink's two operating modes (Start Presenter / Connect as Viewer).
 */
@Composable
fun RoleSelectionScreen(
    onSelectRole: (AppRole) -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(RideLinkColors.Background)
            .safeDrawingPadding(),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .widthIn(max = 520.dp)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = RideLinkSpacing.Xl, vertical = RideLinkSpacing.Xxl),
            verticalArrangement = Arrangement.Center
        ) {
            // Brand Header
            Column {
                Text(
                    text = stringResource(R.string.app_name).uppercase(),
                    style = MaterialTheme.typography.displaySmall,
                    letterSpacing = 4.sp,
                    color = RideLinkColors.TextPrimary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(R.string.home_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = RideLinkColors.TextSecondary
                )
            }

            Spacer(modifier = Modifier.height(RideLinkSpacing.Xxl))

            // Primary Operating Mode Controls
            Column(
                verticalArrangement = Arrangement.spacedBy(RideLinkSpacing.Md)
            ) {
                SectionLabel(text = stringResource(R.string.home_select_mode))
                Spacer(modifier = Modifier.height(2.dp))

                OperatingModeTile(
                    title = stringResource(R.string.home_start_presenter),
                    description = stringResource(R.string.home_presenter_desc),
                    icon = Icons.Default.Navigation,
                    accentColor = RideLinkColors.AccentCobalt,
                    onClick = { onSelectRole(AppRole.PRESENTER) }
                )

                OperatingModeTile(
                    title = stringResource(R.string.home_connect_viewer),
                    description = stringResource(R.string.home_viewer_desc),
                    icon = Icons.Default.Tv,
                    accentColor = RideLinkColors.AccentAmber,
                    onClick = { onSelectRole(AppRole.VIEWER) }
                )
            }
        }
    }
}

@Composable
private fun OperatingModeTile(
    title: String,
    description: String,
    icon: ImageVector,
    accentColor: Color,
    onClick: () -> Unit
) {
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(10.dp),
        color = RideLinkColors.SurfaceInstrument,
        border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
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
                    .background(accentColor)
            )
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = RideLinkSpacing.Lg, vertical = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .background(RideLinkColors.SurfaceElevated, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        tint = accentColor,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(modifier = Modifier.width(RideLinkSpacing.Lg))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleMedium,
                        color = RideLinkColors.TextPrimary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = RideLinkColors.TextSecondary
                    )
                }
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                    contentDescription = null,
                    tint = RideLinkColors.TextMuted,
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Preview(showBackground = true)
@Composable
private fun RoleSelectionPreview() {
    RideLinkTheme {
        RoleSelectionScreen(onSelectRole = {})
    }
}
