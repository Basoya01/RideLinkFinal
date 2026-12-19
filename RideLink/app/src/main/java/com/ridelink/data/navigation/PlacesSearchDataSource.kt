package com.ridelink.data.navigation

import com.ridelink.BuildConfig
import com.ridelink.core.common.RideLinkLogger
import com.ridelink.core.error.RideLinkError
import com.ridelink.core.model.PlacePredictionItem
import com.ridelink.data.network.PlacesApiService
import com.ridelink.data.network.RetrofitClient
import com.ridelink.data.network.model.AutocompleteRequest
import com.ridelink.data.network.model.GoogleApiErrorResponse
import com.ridelink.di.AppPackageName
import com.ridelink.di.MapsApiKey
import com.ridelink.di.SigningSha1Provider
import com.ridelink.domain.navigation.PlacesRepository
import kotlinx.serialization.json.Json
import java.io.IOException
import java.net.SocketTimeoutException
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PlacesSearchDataSource @Inject constructor(
    private val placesApiService: PlacesApiService,
    @MapsApiKey private val apiKey: String = BuildConfig.MAPS_API_KEY,
    @AppPackageName private val appPackageName: String = "com.ridelink",
    @SigningSha1Provider private val signingSha1Provider: @JvmSuppressWildcards () -> String? = { null },
    private val json: Json = RetrofitClient.json
) : PlacesRepository {

    private var sessionToken: String = UUID.randomUUID().toString()

    override suspend fun search(query: String): Result<List<PlacePredictionItem>> {
        val trimmed = query.trim()
        if (trimmed.length < 2) return Result.success(emptyList())

        if (apiKey.isBlank() || apiKey.startsWith("REPLACE_WITH")) {
            return Result.failure(
                RideLinkError.ApiAuthorizationFailed(
                    httpCode = 400,
                    details = "MAPS_API_KEY is missing in secrets.properties."
                )
            )
        }

        return try {
            val response = placesApiService.getAutocompletePredictions(
                request = AutocompleteRequest(input = trimmed, sessionToken = sessionToken),
                apiKey = apiKey
            )

            if (response.isSuccessful) {
                val items = response.body()?.suggestions.orEmpty().mapNotNull { suggestion ->
                    val pred = suggestion.placePrediction ?: return@mapNotNull null
                    val placeId = pred.placeId.ifBlank {
                        pred.place?.removePrefix("places/").orEmpty()
                    }
                    if (placeId.isBlank()) return@mapNotNull null

                    val primary = pred.structuredFormat?.mainText?.text
                        ?: pred.text?.text.orEmpty()
                    val secondary = pred.structuredFormat?.secondaryText?.text.orEmpty()

                    PlacePredictionItem(
                        placeId = placeId,
                        primaryText = primary.ifBlank { placeId },
                        secondaryText = secondary
                    )
                }
                Result.success(items)
            } else {
                val errorBody = response.errorBody()?.string().orEmpty()
                val mapped = mapHttpError(response.code(), errorBody)
                RideLinkLogger.w(TAG, "Places autocomplete failed (HTTP ${response.code()})")
                Result.failure(mapped)
            }
        } catch (e: SocketTimeoutException) {
            RideLinkLogger.w(TAG, "Places autocomplete timed out", e)
            Result.failure(
                RideLinkError.NetworkUnavailable(
                    message = "Destination search timed out. Check internet connectivity.",
                    cause = e
                )
            )
        } catch (e: IOException) {
            RideLinkLogger.w(TAG, "Places autocomplete network error", e)
            Result.failure(
                RideLinkError.NetworkUnavailable(
                    message = "Unable to reach Google Places. Check internet connectivity.",
                    cause = e
                )
            )
        } catch (e: Exception) {
            RideLinkLogger.e(TAG, "Unexpected Places search failure", e)
            Result.failure(RideLinkError.Unexpected("Destination search failed. Please retry.", e))
        }
    }

    private fun mapHttpError(statusCode: Int, rawBody: String): RideLinkError {
        val parsed = runCatching {
            json.decodeFromString<GoogleApiErrorResponse>(rawBody).error
        }.getOrNull()
        val serverMsg = parsed?.message?.take(160)

        return when (statusCode) {
            400 -> RideLinkError.ApiAuthorizationFailed(
                httpCode = 400,
                details = serverMsg ?: "Bad request (HTTP 400). Verify Places API (New) and API key configuration."
            )
            401 -> RideLinkError.ApiAuthorizationFailed(
                httpCode = 401,
                details = "API key unauthorized (HTTP 401). Check MAPS_API_KEY in secrets.properties."
            )
            403 -> {
                val sha1 = signingSha1Provider()?.chunked(2)?.joinToString(":")
                val hint = if (sha1 != null) " ($appPackageName / $sha1)" else ""
                RideLinkError.ApiAuthorizationFailed(
                    httpCode = 403,
                    details = "Places API (New) access denied (HTTP 403). Verify API enablement and key SHA-1 restriction$hint."
                )
            }
            429 -> RideLinkError.ApiQuotaExceeded()
            else -> RideLinkError.Unexpected("Search service unavailable (HTTP $statusCode). Please retry.")
        }
    }

    override fun resetSessionToken() {
        sessionToken = UUID.randomUUID().toString()
    }

    companion object {
        private const val TAG = "PlacesSearch"
    }
}
