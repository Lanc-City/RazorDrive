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

/** One day of opening hours, for example `Monday` and `9:00 AM – 5:00 PM` or `Closed`. */
data class OpeningHoursDay(
    val day: String,
    val hours: String,
)

/**
 * Weekly opening hours of a place.
 *
 * @property days Seven day rows, Monday through Sunday, in that order.
 * @property openNow True when the place is open now, false when it is closed, or null when the
 *   source did not give a current status.
 * @property statusText Optional status detail from the source, such as `Open · Closes 11 PM`.
 */
data class PlaceOpeningHours(
    val days: List<OpeningHoursDay>,
    val openNow: Boolean? = null,
    val statusText: String? = null,
)

/**
 * A place returned by a search provider.
 *
 * @property subtitle Street and area text shown under the name. Can be empty.
 * @property distanceMiles Distance from the search bias point when the search ran.
 * @property fullAddress Full street address when the provider gives one. Can be empty.
 * @property categoryLabel Specific business category such as `Coffee shop` or `Manufacturer`.
 * @property rating Average review score from 0 to 5, or null when unavailable.
 * @property reviewCount Number of reviews behind [rating], or null when unavailable.
 * @property phone Phone number for the place, or empty when unavailable.
 * @property website Website address for the place, or empty when unavailable.
 * @property openingHours Weekly opening hours when available, or null when unavailable.
 * @property osmRef OpenStreetMap reference such as `N123` or `W456`, used to load extra details.
 */
data class PlaceResult(
    val id: String,
    val name: String,
    val subtitle: String,
    val coordinate: GeoPoint,
    val type: PlaceType,
    val distanceMiles: Double?,
    val fullAddress: String = "",
    val categoryLabel: String = "",
    val rating: Double? = null,
    val reviewCount: Int? = null,
    val phone: String = "",
    val website: String = "",
    val openingHours: PlaceOpeningHours? = null,
    val osmRef: String = "",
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
