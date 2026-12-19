package com.ridelink.presentation.presenter

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.ridelink.R
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.PlacePredictionItem
import com.ridelink.presentation.components.ActionableErrorBanner
import com.ridelink.presentation.components.InstrumentDivider
import com.ridelink.presentation.theme.RideLinkColors
import com.ridelink.presentation.theme.RideLinkSpacing
import com.ridelink.presentation.theme.RideLinkTheme

@Composable
fun PresenterSearchBar(
    query: String,
    isSearching: Boolean,
    predictions: List<PlacePredictionItem>,
    searchError: RideLinkError?,
    onBack: () -> Unit,
    onQueryChange: (String) -> Unit,
    onSelectPrediction: (PlacePredictionItem) -> Unit,
    onRetrySearch: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(10.dp),
        color = RideLinkColors.SurfaceOverlay,
        border = BorderStroke(1.dp, RideLinkColors.BorderHairline)
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = RideLinkSpacing.Xs, vertical = RideLinkSpacing.Xs),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.cd_back),
                        tint = RideLinkColors.TextPrimary
                    )
                }

                Icon(
                    imageVector = Icons.Default.Search,
                    contentDescription = null,
                    tint = RideLinkColors.TextMuted,
                    modifier = Modifier
                        .padding(end = RideLinkSpacing.Sm)
                        .size(18.dp)
                )

                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = MaterialTheme.typography.bodyLarge.copy(color = RideLinkColors.TextPrimary),
                    cursorBrush = SolidColor(RideLinkColors.AccentCobalt),
                    modifier = Modifier
                        .weight(1f)
                        .padding(vertical = 10.dp),
                    decorationBox = { innerTextField ->
                        if (query.isEmpty()) {
                            Text(
                                text = stringResource(R.string.search_destination_placeholder),
                                style = MaterialTheme.typography.bodyLarge,
                                color = RideLinkColors.TextMuted,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        innerTextField()
                    }
                )

                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = stringResource(R.string.cd_clear),
                            tint = RideLinkColors.TextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            if (isSearching) {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = RideLinkColors.AccentCobalt,
                    trackColor = RideLinkColors.BorderHairline
                )
            }

            if (searchError != null) {
                ActionableErrorBanner(
                    message = searchError.userMessage,
                    onRetry = if (searchError.isRecoverable) onRetrySearch else null,
                    onDismiss = onDismissError,
                    modifier = Modifier.padding(RideLinkSpacing.Sm)
                )
            }

            if (predictions.isNotEmpty()) {
                InstrumentDivider()
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(max = 220.dp)
                ) {
                    items(predictions, key = { it.placeId }) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectPrediction(item) }
                                .padding(horizontal = RideLinkSpacing.Lg, vertical = RideLinkSpacing.Md)
                        ) {
                            Text(
                                text = item.primaryText,
                                style = MaterialTheme.typography.titleSmall,
                                color = RideLinkColors.TextPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (item.secondaryText.isNotBlank()) {
                                Text(
                                    text = item.secondaryText,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = RideLinkColors.TextSecondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                        InstrumentDivider()
                    }
                }
            }
        }
    }
}

@Preview(showBackground = true, backgroundColor = 0xFF0A0C0F)
@Composable
private fun PresenterSearchBarPreview() {
    RideLinkTheme {
        PresenterSearchBar(
            query = "Bajaj",
            isSearching = false,
            predictions = listOf(
                PlacePredictionItem("1", "Bajaj Auto Limited", "Akurdi, Pune, Maharashtra"),
                PlacePredictionItem("2", "Bajaj Finserv", "Viman Nagar, Pune, Maharashtra")
            ),
            searchError = null,
            onBack = {},
            onQueryChange = {},
            onSelectPrediction = {},
            onRetrySearch = {},
            onDismissError = {},
            modifier = Modifier.padding(12.dp)
        )
    }
}
