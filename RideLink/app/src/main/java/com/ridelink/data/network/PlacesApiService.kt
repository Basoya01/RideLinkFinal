package com.ridelink.data.network

import com.ridelink.data.network.model.AutocompleteRequest
import com.ridelink.data.network.model.AutocompleteResponse
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.Header
import retrofit2.http.Headers
import retrofit2.http.POST

interface PlacesApiService {

    @Headers(
        "X-Goog-FieldMask: suggestions.placePrediction.placeId,suggestions.placePrediction.place,suggestions.placePrediction.structuredFormat,suggestions.placePrediction.text"
    )
    @POST("v1/places:autocomplete")
    suspend fun getAutocompletePredictions(
        @Body request: AutocompleteRequest,
        @Header("X-Goog-Api-Key") apiKey: String
    ): Response<AutocompleteResponse>
}
