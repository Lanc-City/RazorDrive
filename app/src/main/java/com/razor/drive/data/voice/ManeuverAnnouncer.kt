package com.razor.drive.data.voice

import com.razor.drive.model.ManeuverIcon
import com.razor.drive.model.RouteStep
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Tunable values for [ManeuverAnnouncer].
 *
 * @property announceDistanceMeters Distance to a turn at which it is announced as the driver approaches.
 * @property arriveDistanceMeters Distance to the end of the route at which arrival is announced.
 */
data class AnnouncerTuning(
    val announceDistanceMeters: Double = 450.0,
    val arriveDistanceMeters: Double = 160.0,
) {
    init {
        require(announceDistanceMeters > 0.0) { "announceDistanceMeters must be positive" }
        require(arriveDistanceMeters > 0.0) { "arriveDistanceMeters must be positive" }
    }
}

/** Instruction to speak for one maneuver, and whether it is the first instruction of a new route. */
data class ManeuverAnnouncement(
    val text: String,
    val firstOfRoute: Boolean,
)

/**
 * Decides which maneuver to speak, and when, during an active route.
 *
 * - Right after the route starts, the next maneuver is announced once, whatever its distance, so
 *   the driver hears the first instruction shortly after guidance begins. A route with no maneuver
 *   ahead of the arrival step announces nothing at the start.
 * - After that, a maneuver is announced when the driver comes within
 *   [AnnouncerTuning.announceDistanceMeters] of it. The arrival step is announced within
 *   [AnnouncerTuning.arriveDistanceMeters].
 * - Every maneuver is announced once per route. Skipped maneuvers are never announced.
 *
 * Pure Kotlin: the caller feeds progress updates and speaks the returned text.
 */
class ManeuverAnnouncer(private val tuning: AnnouncerTuning = AnnouncerTuning()) {

    private val announcedStepIds = HashSet<String>()
    private var awaitingFirstInstruction = false

    /** Starts a route: forgets all earlier announcements and arms the first instruction. */
    fun onRouteStarted() {
        announcedStepIds.clear()
        awaitingFirstInstruction = true
    }

    /** Ends a route: forgets all announcements. */
    fun onRouteEnded() {
        announcedStepIds.clear()
        awaitingFirstInstruction = false
    }

    /**
     * Checks the maneuver shown in the banner at [distanceToStepMeters]. Returns the instruction
     * to speak now, or null when the driver should not hear anything at this point.
     */
    fun onProgress(step: RouteStep?, distanceToStepMeters: Double): ManeuverAnnouncement? {
        if (step == null) return null
        val arriving = step.icon == ManeuverIcon.ARRIVE
        if (awaitingFirstInstruction && !arriving) {
            awaitingFirstInstruction = false
            if (!announcedStepIds.add(step.id)) return null
            return ManeuverAnnouncement(spokenInstruction(step, distanceToStepMeters), firstOfRoute = true)
        }
        // An arrival step at the start of a route with no maneuvers must not use up the first
        // instruction; arrival is announced later, when the destination is close.
        awaitingFirstInstruction = false
        val threshold = if (arriving) tuning.arriveDistanceMeters else tuning.announceDistanceMeters
        if (distanceToStepMeters > threshold) return null
        if (!announcedStepIds.add(step.id)) return null
        return ManeuverAnnouncement(spokenInstruction(step, distanceToStepMeters), firstOfRoute = false)
    }
}

/**
 * Sentence to speak for [step] when it is [distanceMeters] away, for example
 * "In 0.3 miles, turn right onto 2nd Street".
 */
fun spokenInstruction(step: RouteStep, distanceMeters: Double): String {
    val instruction = step.instruction.trim().ifEmpty { "continue" }.replaceFirstChar { it.lowercaseChar() }
    return "In ${spokenDistance(distanceMeters)}, $instruction"
}

private const val METERS_PER_MILE = 1609.344
private const val METERS_PER_FOOT = 0.3048
private const val FEET_ROUNDING = 50.0
private const val MILES_THRESHOLD_METERS = 0.2 * METERS_PER_MILE

/**
 * Spoken distance for [meters]: miles with one decimal from 0.2 mi up ("0.3 miles", "1 mile"),
 * feet rounded to the nearest 50 below that ("450 feet", "50 feet").
 */
fun spokenDistance(meters: Double): String {
    val safeMeters = meters.coerceAtLeast(0.0)
    if (safeMeters >= MILES_THRESHOLD_METERS) {
        val tenthsOfMile = (safeMeters / METERS_PER_MILE * 10.0).roundToInt().coerceAtLeast(1)
        return when {
            tenthsOfMile == 10 -> "1 mile"
            tenthsOfMile % 10 == 0 -> "${tenthsOfMile / 10} miles"
            else -> String.format(Locale.US, "%.1f miles", tenthsOfMile / 10.0)
        }
    }
    val feet = ((safeMeters / METERS_PER_FOOT) / FEET_ROUNDING).roundToInt() * FEET_ROUNDING.toInt()
    return "${feet.coerceAtLeast(FEET_ROUNDING.toInt())} feet"
}
