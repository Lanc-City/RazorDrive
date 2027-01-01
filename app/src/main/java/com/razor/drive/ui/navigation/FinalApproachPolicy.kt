package com.razor.drive.ui.navigation

import com.razor.drive.model.DrivingRoute
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import com.razor.drive.model.distanceMiles
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/** Side of the road the destination is on, relative to the final approach direction. */
enum class ArrivalSide {
    LEFT,
    RIGHT,
    UNKNOWN,
}

/**
 * Rules for the last stretch of an active route: near-destination reroute gating, an intentional
 * final-approach destination ring, and a stable arrival side derived from the approach geometry.
 * Pure Kotlin: no Android dependency.
 */
object FinalApproachPolicy {
    /** Distance from the destination within which GPS jitter must not trigger a reroute. */
    const val NEAR_DESTINATION_FEET = 800.0

    /** [NEAR_DESTINATION_FEET] in meters. */
    const val NEAR_DESTINATION_METERS = NEAR_DESTINATION_FEET * 0.3048

    /** Minimum lateral destination offset from the approach line that determines its side. */
    const val ARRIVAL_SIDE_MIN_OFFSET_METERS = 4.0

    /** Largest destination-to-route-end gap for which geometry decides the arrival side. */
    const val ARRIVAL_SIDE_MAX_OFFSET_METERS = 80.0

    /** Length of the final route section used to measure the approach heading. */
    const val APPROACH_SAMPLE_METERS = 25.0

    private const val METERS_PER_DEGREE_LATITUDE = 111_194.93

    /** True when [remainingDistanceMeters] is within the near-destination gate. */
    fun isFinalApproach(remainingDistanceMeters: Double?): Boolean =
        remainingDistanceMeters != null &&
            remainingDistanceMeters.isFinite() &&
            remainingDistanceMeters <= NEAR_DESTINATION_METERS

    /**
     * True when an off-route confirmation may trigger a reroute at [remainingDistanceMeters].
     * Inside the near-destination gate a minor GPS offset or heading jitter is ignored.
     */
    fun allowsOffRouteConfirmation(remainingDistanceMeters: Double): Boolean =
        !isFinalApproach(remainingDistanceMeters)

    /**
     * True when the destination marker should be drawn. In preview it always shows. During
     * active navigation the intentional open ring marker shows only on the final approach and
     * only while guidance is on the route.
     */
    fun shouldShowDestinationMarker(
        isNavigating: Boolean,
        offRoute: Boolean,
        remainingDistanceMeters: Double?,
    ): Boolean = !isNavigating || (!offRoute && isFinalApproach(remainingDistanceMeters))

    /**
     * Side of the destination relative to the approach line from [approachStart] to
     * [approachEnd]. The destination is projected onto the right-hand normal of the approach
     * direction. A destination on the approach line (or closer than [minOffsetMeters]) keeps
     * [fallback], so a route that ends exactly at the destination does not flip its side.
     */
    fun arrivalSideFor(
        approachStart: GeoPoint?,
        approachEnd: GeoPoint?,
        destination: GeoPoint,
        fallback: ArrivalSide = ArrivalSide.UNKNOWN,
        minOffsetMeters: Double = ARRIVAL_SIDE_MIN_OFFSET_METERS,
    ): ArrivalSide {
        if (approachStart == null || approachEnd == null) return fallback
        val heading = bearingDegrees(approachStart, approachEnd)
        if (!heading.isFinite()) return fallback
        // Only trust the geometry when the route actually ends at or beside the destination. A
        // destination far from the route end keeps the side already named by the instruction.
        val endGapMeters = distanceMiles(approachEnd, destination) * DrivingRoute.METERS_PER_MILE
        if (!endGapMeters.isFinite() || endGapMeters > ARRIVAL_SIDE_MAX_OFFSET_METERS) return fallback
        val metersPerLon = METERS_PER_DEGREE_LATITUDE * cos(Math.toRadians(approachEnd.latitude))
        val dEast = (destination.longitude - approachEnd.longitude) * metersPerLon
        val dNorth = (destination.latitude - approachEnd.latitude) * METERS_PER_DEGREE_LATITUDE
        if (!dEast.isFinite() || !dNorth.isFinite()) return fallback
        val headingRad = Math.toRadians(heading)
        val lateralRight = dEast * cos(headingRad) - dNorth * sin(headingRad)
        if (abs(lateralRight) < minOffsetMeters) return fallback
        return if (lateralRight > 0.0) ArrivalSide.RIGHT else ArrivalSide.LEFT
    }

    /** Side of [destination] relative to the final section of [route]'s geometry. */
    fun arrivalSideForRoute(
        route: DrivingRoute,
        destination: GeoPoint,
        fallback: ArrivalSide = ArrivalSide.UNKNOWN,
    ): ArrivalSide {
        val geometry = route.geometry
        if (geometry.size < 2) return fallback
        val approachEnd = geometry.last()
        val approachStart = approachPointBeforeEnd(geometry, APPROACH_SAMPLE_METERS)
        return arrivalSideFor(approachStart, approachEnd, destination, fallback)
    }

    /** Reads an arrival side already named in [instruction], or UNKNOWN. */
    fun arrivalSideFromInstruction(instruction: String): ArrivalSide = when {
        instruction.contains("on the left", ignoreCase = true) ||
            instruction.contains("on left", ignoreCase = true) -> ArrivalSide.LEFT
        instruction.contains("on the right", ignoreCase = true) ||
            instruction.contains("on right", ignoreCase = true) -> ArrivalSide.RIGHT
        else -> ArrivalSide.UNKNOWN
    }

    /** Arrival instruction for [side], or [original] when the side is unknown. */
    fun arrivalInstruction(original: String, side: ArrivalSide): String = when (side) {
        ArrivalSide.LEFT -> "Destination is on the left"
        ArrivalSide.RIGHT -> "Destination is on the right"
        ArrivalSide.UNKNOWN -> original
    }

    /**
     * Returns [step] with an arrival instruction whose side matches the final approach geometry
     * of [route]. Non-arrival steps and steps whose side cannot be determined are unchanged.
     */
    fun adjustedArrivalStep(route: DrivingRoute, destination: GeoPoint, step: RouteStep): RouteStep {
        if (step.icon != ManeuverIcon.ARRIVE) return step
        val fallback = arrivalSideFromInstruction(step.instruction)
        val side = arrivalSideForRoute(route, destination, fallback)
        val instruction = arrivalInstruction(step.instruction, side)
        return if (instruction == step.instruction) step else step.copy(instruction = instruction)
    }

    /** Point [distanceMeters] back from the end of [geometry], interpolated on the last segment. */
    internal fun approachPointBeforeEnd(geometry: List<GeoPoint>, distanceMeters: Double): GeoPoint {
        if (geometry.size < 2) return geometry.firstOrNull() ?: GeoPoint(0.0, 0.0)
        var remaining = distanceMeters.coerceAtLeast(0.0)
        var end = geometry.last()
        for (index in geometry.lastIndex downTo 1) {
            val start = geometry[index - 1]
            val segment = distanceMiles(start, end) * DrivingRoute.METERS_PER_MILE
            if (segment >= remaining && segment > 0.0) {
                val fraction = (remaining / segment).coerceIn(0.0, 1.0)
                return GeoPoint(
                    latitude = end.latitude + (start.latitude - end.latitude) * fraction,
                    longitude = end.longitude + (start.longitude - end.longitude) * fraction,
                )
            }
            remaining -= segment
            end = start
        }
        return geometry.first()
    }

    private fun bearingDegrees(from: GeoPoint, to: GeoPoint): Double {
        val lat1 = Math.toRadians(from.latitude)
        val lat2 = Math.toRadians(to.latitude)
        val deltaLon = Math.toRadians(to.longitude - from.longitude)
        val y = sin(deltaLon) * cos(lat2)
        val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(deltaLon)
        return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
    }
}
