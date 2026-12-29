package com.razor.drive.model

import java.util.Locale
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt

/** One OpenStreetMap road with a posted speed limit, normalized to miles per hour. */
data class SpeedLimitRoad(
    val id: Long,
    val maxspeedMph: Int,
    val geometry: List<GeoPoint>,
)

/**
 * Reads OSM `maxspeed` values, converts them to miles per hour, and checks which posted road is
 * under the driver. Pure Kotlin: no network or Android dependency.
 */
object SpeedLimitParser {

    private const val METERS_PER_MILE = 1609.344
    private const val KMH_TO_MPH = 0.621371
    private const val KNOTS_TO_MPH = 1.150779
    private const val MAX_PLAUSIBLE_MPH = 200

    /** A road farther than this from the driver does not count as the current road. */
    const val MATCH_DISTANCE_METERS = 35.0

    private val MPH_UNITS = listOf("mph", "mp/h", "mi/h")
    private val KMH_UNITS = listOf("km/h", "kmh", "kph")
    private val KNOT_UNITS = listOf("knots", "kn")

    /**
     * Converts an OSM `maxspeed` tag to whole miles per hour.
     *
     * - `25 mph` stays 25 mph.
     * - `50 km/h` becomes 31 mph; `knots` values are converted too.
     * - A bare number is read as US-style miles per hour, matching the app's MPH display.
     * - `none`, `signals`, `variable`, `walk`, zero, and unreadable values return null.
     */
    fun parseMph(raw: String?): Int? {
        val text = raw?.trim()?.lowercase(Locale.US) ?: return null
        if (text.isEmpty()) return null
        val compact = text.replace(" ", "")
        val (number, factor) = when {
            MPH_UNITS.any { compact.endsWith(it) } -> numberBefore(compact, MPH_UNITS) to 1.0
            KMH_UNITS.any { compact.endsWith(it) } -> numberBefore(compact, KMH_UNITS) to KMH_TO_MPH
            KNOT_UNITS.any { compact.endsWith(it) } -> numberBefore(compact, KNOT_UNITS) to KNOTS_TO_MPH
            else -> compact.toDoubleOrNull() to 1.0
        }
        val value = number ?: return null
        if (value <= 0.0) return null
        val mph = (value * factor).roundToInt()
        return mph.takeIf { it in 1..MAX_PLAUSIBLE_MPH }
    }

    private fun numberBefore(text: String, units: List<String>): Double? {
        val unit = units.firstOrNull { text.endsWith(it) } ?: return null
        return text.removeSuffix(unit).toDoubleOrNull()
    }

    /**
     * Returns the speed limit of the road nearest to [position], or null when no road lies within
     * [maxDistanceMeters]. When two roads are equally near, the first one wins.
     */
    fun nearestLimitMph(
        position: GeoPoint,
        roads: List<SpeedLimitRoad>,
        maxDistanceMeters: Double = MATCH_DISTANCE_METERS,
    ): Int? {
        var bestDistance = Double.MAX_VALUE
        var bestLimit: Int? = null
        for (road in roads) {
            val distance = distanceToPathMeters(position, road.geometry)
            if (distance <= maxDistanceMeters && distance < bestDistance) {
                bestDistance = distance
                bestLimit = road.maxspeedMph
            }
        }
        return bestLimit
    }

    /** Shortest distance in meters from [position] to the polyline [path]. */
    fun distanceToPathMeters(position: GeoPoint, path: List<GeoPoint>): Double {
        if (path.isEmpty()) return Double.MAX_VALUE
        if (path.size == 1) return distanceMiles(position, path[0]) * METERS_PER_MILE
        var best = Double.MAX_VALUE
        for (index in 0 until path.size - 1) {
            best = min(best, distanceToSegmentMeters(position, path[index], path[index + 1]))
        }
        return best
    }

    /**
     * Distance in meters from [position] to the line segment between [start] and [end]. Uses a flat
     * local projection, which is accurate for the short road segments used here.
     */
    fun distanceToSegmentMeters(position: GeoPoint, start: GeoPoint, end: GeoPoint): Double {
        val metersPerLat = 111_320.0
        val metersPerLng = 111_320.0 * cos(Math.toRadians(position.latitude))
        val endX = (end.longitude - start.longitude) * metersPerLng
        val endY = (end.latitude - start.latitude) * metersPerLat
        val posX = (position.longitude - start.longitude) * metersPerLng
        val posY = (position.latitude - start.latitude) * metersPerLat
        val lengthSquared = endX * endX + endY * endY
        val fraction = if (lengthSquared == 0.0) {
            0.0
        } else {
            ((posX * endX + posY * endY) / lengthSquared).coerceIn(0.0, 1.0)
        }
        return hypot(posX - fraction * endX, posY - fraction * endY)
    }
}
