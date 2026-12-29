package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import kotlinx.coroutines.CancellationException

/** Result of one place search. */
sealed interface PlaceSearchOutcome {
    data class Success(
        val places: List<PlaceResult>,
        val provider: SearchProvider,
        val usedFallback: Boolean,
    ) : PlaceSearchOutcome

    data class Failure(val failure: SearchFailure) : PlaceSearchOutcome
}

/**
 * Searches places with the key-free providers, Google first.
 *
 * When [search] allows Google, the key-free Google web search runs first. Empty results, an
 * error, or a timeout fall through to Photon. Nominatim runs after a Photon failure or empty
 * answer, and only when the caller allows the fallback. While "Use without Google" is on the
 * caller passes `googleAllowed = false`, so Google is never called and the search stays on Photon
 * and Nominatim. No API key is asked for, stored, or sent. A fallback that also returns nothing is
 * a successful result with no places.
 */
class PlaceSearchRepository(
    private val google: PlaceSearchService,
    private val photon: PlaceSearchService,
    private val nominatim: PlaceSearchService,
) {
    /**
     * @param query Search text. Must not be blank.
     * @param bias Point the results are ranked around, normally the current map center.
     * @param allowFallback True to try Nominatim when Photon gives no usable results.
     * @param googleAllowed False while "Use without Google" is on; Google is then never called.
     */
    suspend fun search(
        query: String,
        bias: GeoPoint,
        allowFallback: Boolean,
        googleAllowed: Boolean = true,
    ): PlaceSearchOutcome {
        if (googleAllowed) {
            val googlePlaces = runSafely { google.search(query, bias) }.getOrNull()
            if (!googlePlaces.isNullOrEmpty()) {
                return PlaceSearchOutcome.Success(
                    places = googlePlaces,
                    provider = SearchProvider.GOOGLE,
                    usedFallback = false,
                )
            }
        }
        val primaryPlaces = runSafely { photon.search(query, bias) }.getOrNull()
        if (!primaryPlaces.isNullOrEmpty()) {
            return PlaceSearchOutcome.Success(
                places = primaryPlaces,
                provider = SearchProvider.PHOTON,
                usedFallback = googleAllowed,
            )
        }
        if (!allowFallback) {
            return if (primaryPlaces != null) {
                PlaceSearchOutcome.Success(emptyList(), SearchProvider.PHOTON, usedFallback = googleAllowed)
            } else {
                PlaceSearchOutcome.Failure(SearchFailure.FALLBACK_DISABLED)
            }
        }
        val fallbackPlaces = runSafely { nominatim.search(query, bias) }.getOrNull()
            ?: return PlaceSearchOutcome.Failure(SearchFailure.NETWORK)
        return PlaceSearchOutcome.Success(
            places = fallbackPlaces,
            provider = SearchProvider.NOMINATIM,
            usedFallback = true,
        )
    }

    private suspend fun runSafely(block: suspend () -> List<PlaceResult>): Result<List<PlaceResult>> = try {
        Result.success(block())
    } catch (error: CancellationException) {
        throw error
    } catch (error: Exception) {
        Result.failure(error)
    }
}
