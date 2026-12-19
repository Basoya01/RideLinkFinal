package com.ridelink.data.network.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class AutocompleteRequest(
    @SerialName("input") val input: String,
    @SerialName("sessionToken") val sessionToken: String? = null
)

@Serializable
data class AutocompleteResponse(
    @SerialName("suggestions") val suggestions: List<AutocompleteSuggestion> = emptyList()
)

@Serializable
data class AutocompleteSuggestion(
    @SerialName("placePrediction") val placePrediction: PlacePrediction? = null
)

@Serializable
data class PlacePrediction(
    @SerialName("place") val place: String? = null,
    @SerialName("placeId") val placeId: String = "",
    @SerialName("text") val text: FormattedText? = null,
    @SerialName("structuredFormat") val structuredFormat: StructuredFormat? = null
)

@Serializable
data class FormattedText(
    @SerialName("text") val text: String = ""
)

@Serializable
data class StructuredFormat(
    @SerialName("mainText") val mainText: FormattedText? = null,
    @SerialName("secondaryText") val secondaryText: FormattedText? = null
)

@Serializable
data class GoogleApiErrorResponse(
    @SerialName("error") val error: GoogleApiErrorDetail? = null
)

@Serializable
data class GoogleApiErrorDetail(
    @SerialName("code") val code: Int? = null,
    @SerialName("message") val message: String? = null,
    @SerialName("status") val status: String? = null
)
