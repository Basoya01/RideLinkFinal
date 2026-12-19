package com.ridelink.data.navigation

import com.ridelink.core.error.RideLinkError
import com.ridelink.data.network.PlacesApiService
import com.ridelink.data.network.model.AutocompleteRequest
import com.ridelink.data.network.model.AutocompleteResponse
import com.ridelink.data.network.model.AutocompleteSuggestion
import com.ridelink.data.network.model.FormattedText
import com.ridelink.data.network.model.PlacePrediction
import com.ridelink.data.network.model.StructuredFormat
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import retrofit2.Response
import java.io.IOException
import java.net.SocketTimeoutException

class PlacesSearchDataSourceTest {

    private class FakePlacesApiService : PlacesApiService {
        var lastRequest: AutocompleteRequest? = null
        var responseHandler: (suspend (AutocompleteRequest, String) -> Response<AutocompleteResponse>)? = null

        override suspend fun getAutocompletePredictions(
            request: AutocompleteRequest,
            apiKey: String
        ): Response<AutocompleteResponse> {
            lastRequest = request
            val handler = responseHandler ?: throw IllegalStateException("Handler not set")
            return handler(request, apiKey)
        }
    }

    @Test
    fun queryShorterThanTwoCharsReturnsEmptyImmediately() = runTest {
        val fakeService = FakePlacesApiService()
        val dataSource = PlacesSearchDataSource(
            placesApiService = fakeService,
            apiKey = "VALID_TEST_KEY"
        )

        val result = dataSource.search("a")
        assertTrue(result.isSuccess)
        assertTrue(result.getOrThrow().isEmpty())
    }

    @Test
    fun blankOrPlaceholderApiKeyReturnsAuthorizationError() = runTest {
        val dataSource = PlacesSearchDataSource(
            placesApiService = FakePlacesApiService(),
            apiKey = "REPLACE_WITH_YOUR_API_KEY"
        )

        val result = dataSource.search("Pune")
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull()
        assertTrue("Expected ApiAuthorizationFailed, got $err", err is RideLinkError.ApiAuthorizationFailed)
    }

    @Test
    fun successfulResponseParsesPredictionsAndResetsSessionToken() = runTest {
        val fakeResponse = AutocompleteResponse(
            suggestions = listOf(
                AutocompleteSuggestion(
                    placePrediction = PlacePrediction(
                        place = "places/ChIJ123",
                        placeId = "ChIJ123",
                        text = FormattedText("Bajaj Auto Limited, Pune"),
                        structuredFormat = StructuredFormat(
                            mainText = FormattedText("Bajaj Auto Limited"),
                            secondaryText = FormattedText("Akurdi, Pune")
                        )
                    )
                )
            )
        )

        val fakeService = FakePlacesApiService().apply {
            responseHandler = { req, key ->
                assertEquals("Bajaj", req.input)
                assertEquals("VALID_TEST_KEY", key)
                Response.success(fakeResponse)
            }
        }

        val dataSource = PlacesSearchDataSource(
            placesApiService = fakeService,
            apiKey = "VALID_TEST_KEY"
        )

        val result = dataSource.search("Bajaj")
        assertTrue(result.isSuccess)
        val items = result.getOrThrow()
        assertEquals(1, items.size)
        assertEquals("ChIJ123", items[0].placeId)
        assertEquals("Bajaj Auto Limited", items[0].primaryText)
        assertEquals("Akurdi, Pune", items[0].secondaryText)

        val firstToken = fakeService.lastRequest?.sessionToken
        dataSource.resetSessionToken()
        dataSource.search("Bajaj")
        assertNotEquals(firstToken, fakeService.lastRequest?.sessionToken)
    }

    @Test
    fun http400ReturnsApiAuthorizationFailedWithServerDetail() = runTest {
        val errorJson = """
            {"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT"}}
        """.trimIndent()
        val fakeService = FakePlacesApiService().apply {
            responseHandler = { _, _ ->
                Response.error(400, errorJson.toResponseBody("application/json".toMediaType()))
            }
        }

        val dataSource = PlacesSearchDataSource(placesApiService = fakeService, apiKey = "BAD_KEY")
        val result = dataSource.search("Pune")
        assertTrue(result.isFailure)
        val err = result.exceptionOrNull() as? RideLinkError.ApiAuthorizationFailed
        assertTrue(err != null)
        assertEquals(400, err?.httpCode)
        assertTrue(err?.userMessage?.contains("API key not valid.") == true)
    }

    @Test
    fun http403ReturnsApiAuthorizationFailedWithFormattedSha1Hint() = runTest {
        val fakeService = FakePlacesApiService().apply {
            responseHandler = { _, _ ->
                Response.error(403, "{}".toResponseBody("application/json".toMediaType()))
            }
        }

        val dataSource = PlacesSearchDataSource(
            placesApiService = fakeService,
            apiKey = "KEY",
            appPackageName = "com.ridelink",
            signingSha1Provider = { "AABBCCDD" }
        )

        val result = dataSource.search("Pune")
        val err = result.exceptionOrNull() as? RideLinkError.ApiAuthorizationFailed
        assertTrue(err != null)
        assertEquals(403, err?.httpCode)
        assertTrue(err?.userMessage?.contains("com.ridelink") == true)
        assertTrue(err?.userMessage?.contains("AA:BB:CC:DD") == true)
    }

    @Test
    fun http429ReturnsApiQuotaExceeded() = runTest {
        val fakeService = FakePlacesApiService().apply {
            responseHandler = { _, _ ->
                Response.error(429, "{}".toResponseBody("application/json".toMediaType()))
            }
        }
        val dataSource = PlacesSearchDataSource(placesApiService = fakeService, apiKey = "KEY")
        assertTrue(dataSource.search("Pune").exceptionOrNull() is RideLinkError.ApiQuotaExceeded)
    }

    @Test
    fun ioAndTimeoutExceptionsReturnNetworkUnavailable() = runTest {
        val ioService = FakePlacesApiService().apply {
            responseHandler = { _, _ -> throw IOException("Connection reset") }
        }
        val ioSource = PlacesSearchDataSource(placesApiService = ioService, apiKey = "KEY")
        assertTrue(ioSource.search("Pune").exceptionOrNull() is RideLinkError.NetworkUnavailable)

        val timeoutService = FakePlacesApiService().apply {
            responseHandler = { _, _ -> throw SocketTimeoutException("Read timed out") }
        }
        val timeoutSource = PlacesSearchDataSource(placesApiService = timeoutService, apiKey = "KEY")
        assertTrue(timeoutSource.search("Pune").exceptionOrNull() is RideLinkError.NetworkUnavailable)
    }
}
