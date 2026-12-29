package com.razor.drive.data.places

import com.razor.drive.FakePlaceSearchService
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import com.razor.drive.testPlace
import java.io.IOException
import java.net.SocketTimeoutException
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceSearchRepositoryTest {

    private val bias = GeoPoint(latitude = 37.7749, longitude = -122.4194)

    private fun repository(
        google: FakePlaceSearchService,
        photon: FakePlaceSearchService,
        nominatim: FakePlaceSearchService,
    ) = PlaceSearchRepository(google, photon, nominatim)

    @Test
    fun googleResults_areReturnedFirstWithoutCallingFallbacks() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = listOf(testPlace("g1")))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = listOf(testPlace("p1")))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("blue bottle", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(listOf(testPlace("g1")), success.places)
        assertEquals(SearchProvider.GOOGLE, success.provider)
        assertFalse(success.usedFallback)
        assertEquals(listOf<Pair<String, GeoPoint>>("blue bottle" to bias), google.calls)
        assertTrue(photon.calls.isEmpty())
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleEmpty_usesPhotonWithFallbackMark() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = emptyList())
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = listOf(testPlace("p1")))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("blue bottle", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(listOf(testPlace("p1")), success.places)
        assertEquals(SearchProvider.PHOTON, success.provider)
        assertTrue(success.usedFallback)
        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleError_usesPhotonWithFallbackMark() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, error = IOException("offline"))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = listOf(testPlace("p1")))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(SearchProvider.PHOTON, success.provider)
        assertTrue(success.usedFallback)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleTimeout_usesPhotonWithFallbackMark() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, error = SocketTimeoutException("timeout"))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = listOf(testPlace("p1")))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(listOf(testPlace("p1")), success.places)
        assertEquals(SearchProvider.PHOTON, success.provider)
        assertTrue(success.usedFallback)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleAndPhotonFail_usesNominatimWhenFallbackIsAllowed() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, error = IOException("offline"))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, error = IOException("offline"))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(listOf(testPlace("n1")), success.places)
        assertEquals(SearchProvider.NOMINATIM, success.provider)
        assertTrue(success.usedFallback)
        assertEquals(1, google.calls.size)
        assertEquals(1, photon.calls.size)
        assertEquals(1, nominatim.calls.size)
    }

    @Test
    fun googleEmptyAndPhotonEmpty_usesNominatimWhenFallbackIsAllowed() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = emptyList())
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = emptyList())
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(SearchProvider.NOMINATIM, success.provider)
        assertTrue(success.usedFallback)
    }

    @Test
    fun googleNotAllowed_skipsGoogleAndUsesPhotonWithoutFallbackMark() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = listOf(testPlace("g1")))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = listOf(testPlace("p1")))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim)
            .search("blue bottle", bias, allowFallback = true, googleAllowed = false)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(listOf(testPlace("p1")), success.places)
        assertEquals(SearchProvider.PHOTON, success.provider)
        assertFalse(success.usedFallback)
        assertTrue(google.calls.isEmpty())
        assertEquals(1, photon.calls.size)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun googleNotAllowedAndPhotonEmpty_usesNominatimWhenFallbackIsAllowed() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = listOf(testPlace("g1")))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = emptyList())
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim)
            .search("pizza", bias, allowFallback = true, googleAllowed = false)

        val success = outcome as PlaceSearchOutcome.Success
        assertEquals(SearchProvider.NOMINATIM, success.provider)
        assertTrue(success.usedFallback)
        assertTrue(google.calls.isEmpty())
        assertEquals(1, nominatim.calls.size)
    }

    @Test
    fun photonFailure_reportsFallbackDisabledWhenFallbackIsOff() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = emptyList())
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, error = IOException("offline"))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = false)

        assertEquals(PlaceSearchOutcome.Failure(SearchFailure.FALLBACK_DISABLED), outcome)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun photonNoResults_reportsNoResultsWhenFallbackIsOff() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = emptyList())
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = emptyList())
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = listOf(testPlace("n1")))

        val outcome = repository(google, photon, nominatim).search("nowhere", bias, allowFallback = false)

        val success = outcome as PlaceSearchOutcome.Success
        assertTrue(success.places.isEmpty())
        assertEquals(SearchProvider.PHOTON, success.provider)
        assertTrue(success.usedFallback)
        assertTrue(nominatim.calls.isEmpty())
    }

    @Test
    fun allProvidersFail_reportsNetworkFailure() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, error = IOException("offline"))
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, error = IOException("offline"))
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, error = IOException("offline"))

        val outcome = repository(google, photon, nominatim).search("pizza", bias, allowFallback = true)

        assertEquals(PlaceSearchOutcome.Failure(SearchFailure.NETWORK), outcome)
    }

    @Test
    fun allProvidersEmpty_returnsEmptyFallbackResult() = runTest {
        val google = FakePlaceSearchService(SearchProvider.GOOGLE, results = emptyList())
        val photon = FakePlaceSearchService(SearchProvider.PHOTON, results = emptyList())
        val nominatim = FakePlaceSearchService(SearchProvider.NOMINATIM, results = emptyList())

        val outcome = repository(google, photon, nominatim).search("nowhere", bias, allowFallback = true)

        val success = outcome as PlaceSearchOutcome.Success
        assertTrue(success.places.isEmpty())
        assertEquals(SearchProvider.NOMINATIM, success.provider)
        assertTrue(success.usedFallback)
        assertEquals(1, nominatim.calls.size)
    }
}
