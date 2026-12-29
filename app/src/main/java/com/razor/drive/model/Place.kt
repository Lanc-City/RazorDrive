package com.razor.drive.model

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import com.razor.drive.R

/** Broad category of a place, used to pick the result row icon. */
enum class PlaceType(
    @param:DrawableRes val iconRes: Int,
    @param:StringRes val labelRes: Int,
) {
    FOOD(R.drawable.ic_category_food, R.string.place_type_food),
    SHOPPING(R.drawable.ic_category_shopping, R.string.place_type_shopping),
    LODGING(R.drawable.ic_category_lodging, R.string.place_type_lodging),
    TRAVEL(R.drawable.ic_category_travel, R.string.place_type_travel),
    PARK(R.drawable.ic_category_park, R.string.place_type_park),
    PLACE(R.drawable.ic_category_place, R.string.place_type_place),
}

/**
 * A place returned by a search provider.
 *
 * @property subtitle Street and area text shown under the name. Can be empty.
 * @property distanceMiles Distance from the search bias point when the search ran.
 */
data class PlaceResult(
    val id: String,
    val name: String,
    val subtitle: String,
    val coordinate: GeoPoint,
    val type: PlaceType,
    val distanceMiles: Double?,
)

/** Key-free search provider that produced a result list. */
enum class SearchProvider { GOOGLE, PHOTON, NOMINATIM }

/** Why a place search returned no results. */
enum class SearchFailure {
    /** All allowed providers failed, or the fallback failed too. */
    NETWORK,

    /** Photon failed and the user turned the Nominatim fallback off. */
    FALLBACK_DISABLED,
}
