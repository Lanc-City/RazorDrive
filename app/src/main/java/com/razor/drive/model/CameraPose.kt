package com.razor.drive.model

import kotlin.math.abs

/**
 * A map camera pose.
 *
 * @property target The coordinate at the center of the map.
 * @property zoom MapLibre zoom level.
 * @property tilt Pitch in degrees. 0 is flat 2D. Larger values tilt the map toward the horizon.
 * @property bearing Compass heading in degrees at the top of the screen. 0 is north-up.
 */
data class CameraPose(
    val target: GeoPoint,
    val zoom: Double,
    val tilt: Double,
    val bearing: Double,
)

/** Wraps [degrees] into the range 0 until 360. */
fun normalizeBearing(degrees: Double): Double = ((degrees % 360.0) + 360.0) % 360.0

/** Wraps [degrees] into the range -180 until 180. */
fun normalizeAngleDelta(degrees: Double): Double = normalizeBearing(degrees + 180.0) - 180.0

/** Shortest signed turn from [fromDegrees] to [toDegrees], in the range -180 until 180. */
fun shortestAngleDelta(fromDegrees: Double, toDegrees: Double): Double =
    normalizeAngleDelta(toDegrees - fromDegrees)

private fun normalizeLongitude(longitude: Double): Double {
    val wrapped = normalizeAngleDelta(longitude)
    return if (wrapped == -180.0 && longitude > 0.0) 180.0 else wrapped
}

/**
 * Moves this pose toward [goal] by the fraction [alpha] (0 = no movement, 1 = arrive).
 *
 * Bearings take the shortest turn, so 350° to 10° turns 20° clockwise instead of spinning the long way.
 */
fun CameraPose.approach(goal: CameraPose, alpha: Float): CameraPose {
    val t = alpha.toDouble().coerceIn(0.0, 1.0)
    val longitudeDelta = normalizeAngleDelta(goal.target.longitude - target.longitude)
    return CameraPose(
        target = GeoPoint(
            latitude = target.latitude + (goal.target.latitude - target.latitude) * t,
            longitude = normalizeLongitude(target.longitude + longitudeDelta * t),
        ),
        zoom = zoom + (goal.zoom - zoom) * t,
        tilt = tilt + (goal.tilt - tilt) * t,
        bearing = normalizeBearing(bearing + shortestAngleDelta(bearing, goal.bearing) * t),
    )
}

/** True when this pose is within the given tolerances of [other]. Used to end the camera animation. */
fun CameraPose.isCloseTo(
    other: CameraPose,
    positionEpsilon: Double = 1e-6,
    zoomEpsilon: Double = 1e-3,
    angleEpsilon: Double = 0.02,
): Boolean =
    abs(target.latitude - other.target.latitude) <= positionEpsilon &&
        abs(normalizeAngleDelta(target.longitude - other.target.longitude)) <= positionEpsilon &&
        abs(zoom - other.zoom) <= zoomEpsilon &&
        abs(tilt - other.tilt) <= angleEpsilon &&
        abs(shortestAngleDelta(bearing, other.bearing)) <= angleEpsilon
