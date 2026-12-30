package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.SearchFailure
import com.razor.drive.model.SearchProvider
import com.razor.drive.model.distanceMiles
import java.util.Locale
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
 *
 * Every provider list is ranked for the query and toward [bias] before it is returned, so places
 * whose name or category matches the typed text come first, nearby matches beat distant ones, and
 * short prefixes such as "pa" or "pa fit" do not bring back unrelated addresses or state codes
 * when a real name match exists.
 */
class PlaceSearchRepository(
    private val google: PlaceSearchService,
    private val photon: PlaceSearchService,
    private val nominatim: PlaceSearchService,
) {
    /**
     * @param query Search text. Must not be blank.
     * @param bias Point the results are ranked around, normally the current device location.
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
                    places = rankPlaces(googlePlaces, query, bias),
                    provider = SearchProvider.GOOGLE,
                    usedFallback = false,
                )
            }
        }
        val primaryPlaces = runSafely { photon.search(query, bias) }.getOrNull()
        if (!primaryPlaces.isNullOrEmpty()) {
            return PlaceSearchOutcome.Success(
                places = rankPlaces(primaryPlaces, query, bias),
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
            places = rankPlaces(fallbackPlaces, query, bias),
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

/**
 * Ranks [places] for [query] around [bias].
 *
 * Matching the typed words in the place name or category is the strongest signal, and a name that
 * starts with the typed text gets an extra boost. Distance from [bias] breaks ties and pulls local
 * places ahead of far ones with the same match. When at least one place matches every query word in
 * its name or category, only those full matches stay, so a partial query such as "pa" or
 * "pa fit" does not return unrelated addresses or far-away names that only share a state code.
 * When no place matches the query, every result stays, ordered by match quality and then distance.
 */
internal fun rankPlaces(places: List<PlaceResult>, query: String, bias: GeoPoint): List<PlaceResult> {
    val queryTokens = queryTokens(query)
    if (queryTokens.isEmpty()) {
        return places.sortedBy { place -> place.distanceMiles ?: distanceMiles(bias, place.coordinate) }
    }
    val scored = places.mapIndexed { index, place ->
        ScoredPlace(place, index, scorePlace(place, queryTokens, bias))
    }
    val fullMatches = scored.filter { it.score.fullTitleMatch }
    val pool = if (fullMatches.isNotEmpty()) fullMatches else scored
    return pool.sortedWith(
        compareByDescending<ScoredPlace> { it.score.total }
            .thenBy { it.score.distanceMiles }
            .thenBy { it.index },
    ).map { it.place }
}

private data class PlaceScore(
    val total: Double,
    val fullTitleMatch: Boolean,
    val distanceMiles: Double,
)

private data class ScoredPlace(
    val place: PlaceResult,
    val index: Int,
    val score: PlaceScore,
)

private fun scorePlace(place: PlaceResult, queryTokens: List<String>, bias: GeoPoint): PlaceScore {
    val nameWords = nameWords(place)
    val categoryWords = searchTokens(place.categoryLabel)
    val nameScores = queryTokens.map { token -> bestWordScore(token, nameWords) }
    val titleScores = queryTokens.map { token ->
        maxOf(bestWordScore(token, nameWords), bestWordScore(token, categoryWords) * CATEGORY_WEIGHT)
    }
    val nameAverage = nameScores.average()
    val titleAverage = titleScores.average()
    val compactName = nameWords.joinToString("")
    val compactQuery = queryTokens.joinToString("")
    val prefixBonus = if (compactQuery.isNotEmpty() && compactName.startsWith(compactQuery)) {
        NAME_PREFIX_BONUS
    } else {
        0.0
    }
    val detailWords = searchTokens(place.subtitle + " " + place.fullAddress)
    val detailAverage = queryTokens.map { token -> bestWordScore(token, detailWords) }.average()
    val distance = place.distanceMiles ?: distanceMiles(bias, place.coordinate)
    val proximity = 1.0 / (1.0 + distance.coerceAtLeast(0.0) / PROXIMITY_MILES)
    val relevance = (maxOf(nameAverage, titleAverage) + prefixBonus) * TITLE_WEIGHT +
        detailAverage * DETAIL_WEIGHT
    return PlaceScore(
        total = relevance + proximity * PROXIMITY_WEIGHT,
        fullTitleMatch = titleScores.all { it > 0.0 },
        distanceMiles = distance,
    )
}

/** Highest score for how one query word matches any word of a name or category list. */
private fun bestWordScore(token: String, words: List<String>): Double {
    var best = 0.0
    for (index in words.indices) {
        val word = words[index]
        val score = when {
            word == token -> if (index == 0) 1.0 else 0.78
            word.startsWith(token) -> if (index == 0) 0.9 else 0.68
            token.length >= 3 && word.contains(token) -> 0.3
            else -> 0.0
        }
        if (score > best) best = score
    }
    return best
}

/**
 * Name words used for matching. A trailing two-letter US state code is dropped when the address
 * ends with that state, so "Starlinx Fireplace PA" does not count as a name match for "pa".
 */
private fun nameWords(place: PlaceResult): List<String> {
    val words = searchTokens(place.name)
    if (words.size <= 1) return words
    val last = words.last()
    if (last.length != 2) return words
    if (last !in US_STATE_CODES) return words
    val code = last.uppercase(Locale.US)
    val address = place.fullAddress.ifBlank { place.subtitle }.uppercase(Locale.US)
    val mentionsState = address.contains(", $code") || address.endsWith(" $code") || address.endsWith(",$code")
    return if (mentionsState) words.dropLast(1) else words
}

private fun queryTokens(query: String): List<String> {
    val tokens = searchTokens(query)
    val meaningful = tokens.filter { it !in QUERY_STOP_WORDS }
    return meaningful.ifEmpty { tokens }
}

private fun searchTokens(text: String): List<String> =
    text.lowercase(Locale.US).split(TOKEN_SPLIT).filter { it.isNotEmpty() }

private val TOKEN_SPLIT = Regex("[^\\p{L}\\p{N}]+")

/** Filler words ignored for matching unless the query has no other words. */
private val QUERY_STOP_WORDS = setOf("near", "me")

private val US_STATE_CODES = setOf(
    "al", "ak", "az", "ar", "ca", "co", "ct", "de", "fl", "ga", "hi", "id", "il", "in", "ia",
    "ks", "ky", "la", "me", "md", "ma", "mi", "mn", "ms", "mo", "mt", "ne", "nv", "nh", "nj",
    "nm", "ny", "nc", "nd", "oh", "ok", "or", "pa", "ri", "sc", "sd", "tn", "tx", "ut", "vt",
    "va", "wa", "wv", "wi", "wy", "dc",
)

private const val TITLE_WEIGHT = 1000.0
private const val DETAIL_WEIGHT = 120.0
private const val PROXIMITY_WEIGHT = 600.0
private const val PROXIMITY_MILES = 3.0
private const val NAME_PREFIX_BONUS = 0.12
private const val CATEGORY_WEIGHT = 0.85
