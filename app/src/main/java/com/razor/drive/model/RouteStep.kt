package com.razor.drive.model

/** Icon for a turn-by-turn maneuver. */
enum class ManeuverIcon {
    STRAIGHT,
    SLIGHT_LEFT,
    LEFT,
    SHARP_LEFT,
    SLIGHT_RIGHT,
    RIGHT,
    SHARP_RIGHT,
    U_TURN,
    ROUNDABOUT,
    ARRIVE,
}

/**
 * A single maneuver on a driving route, built from an OSRM or Valhalla step.
 *
 * @property id Stable id, unique within the route.
 * @property instruction Instruction text for the banner, for example "Turn right onto Market Street".
 * @property icon Icon to show next to [instruction].
 * @property location Point where the maneuver starts.
 * @property distanceMeters Length of the road section that follows this maneuver.
 * @property durationSeconds Expected time for the road section that follows this maneuver.
 * @property roadName Name of the road that follows the maneuver. Can be empty.
 * @property ref Route number of that road, such as `I 10` or `US 30`. Can be empty.
 */
data class RouteStep(
    val id: String,
    val instruction: String,
    val icon: ManeuverIcon,
    val location: GeoPoint,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val roadName: String,
    val ref: String = "",
)

/**
 * Picks the icon for an OSRM maneuver.
 *
 * @param type OSRM maneuver type, such as `turn`, `fork`, or `arrive`.
 * @param modifier OSRM maneuver modifier, such as `left`, `slight right`, or `uturn`. Can be empty.
 */
fun maneuverIconFor(type: String, modifier: String): ManeuverIcon = when (type) {
    "arrive" -> ManeuverIcon.ARRIVE
    "roundabout", "rotary", "roundabout turn", "exit roundabout", "exit rotary" -> ManeuverIcon.ROUNDABOUT
    "depart" -> ManeuverIcon.STRAIGHT
    else -> when (modifier) {
        "left" -> ManeuverIcon.LEFT
        "slight left" -> ManeuverIcon.SLIGHT_LEFT
        "sharp left" -> ManeuverIcon.SHARP_LEFT
        "right" -> ManeuverIcon.RIGHT
        "slight right" -> ManeuverIcon.SLIGHT_RIGHT
        "sharp right" -> ManeuverIcon.SHARP_RIGHT
        "uturn" -> ManeuverIcon.U_TURN
        else -> ManeuverIcon.STRAIGHT
    }
}

/**
 * Builds instruction text from OSRM step fields.
 *
 * @param type OSRM maneuver type, such as `turn` or `roundabout`.
 * @param modifier OSRM maneuver modifier, such as `left` or `slight right`. Can be empty.
 * @param roadName Road that follows the maneuver. Can be empty.
 * @param exitNumber Roundabout exit number, or 0 when the step has none.
 */
fun instructionFor(type: String, modifier: String, roadName: String, exitNumber: Int = 0): String {
    val road = roadName.trim()
    val onto = if (road.isEmpty()) "" else " onto $road"
    val side = when (modifier) {
        "left", "slight left" -> " left"
        "right", "slight right" -> " right"
        else -> ""
    }
    val onSide = when (modifier) {
        "left", "slight left" -> " on the left"
        "right", "slight right" -> " on the right"
        else -> ""
    }
    return when (type) {
        "depart" -> if (road.isEmpty()) "Head out" else "Head out on $road"
        "arrive" -> when (modifier) {
            "left" -> "Destination is on the left"
            "right" -> "Destination is on the right"
            else -> "Arrive at destination"
        }
        "turn" -> when (modifier) {
            "left" -> "Turn left"
            "right" -> "Turn right"
            "slight left" -> "Turn slightly left"
            "slight right" -> "Turn slightly right"
            "sharp left" -> "Make a sharp left"
            "sharp right" -> "Make a sharp right"
            "uturn" -> "Make a U-turn"
            else -> "Continue straight"
        } + onto
        "new name", "notification" -> "Continue$onto"
        "continue" -> when (modifier) {
            "left", "slight left" -> "Keep left"
            "right", "slight right" -> "Keep right"
            "uturn" -> "Make a U-turn"
            else -> "Continue"
        } + onto
        "merge" -> "Merge$side$onto"
        "fork" -> if (side.isEmpty()) "Continue straight$onto" else "Keep$side$onto"
        "end of road" -> "Turn$side at the end of the road$onto"
        "roundabout", "rotary" -> if (exitNumber > 0) {
            "At the roundabout, take exit $exitNumber$onto"
        } else {
            "Enter the roundabout$onto"
        }
        "roundabout turn" -> "At the roundabout, take the exit$onto"
        "exit roundabout", "exit rotary" -> "Exit the roundabout$onto"
        "on ramp", "ramp" -> "Take the ramp$onSide$onto"
        "off ramp" -> "Take the exit$onSide$onto"
        else -> "Continue$onto"
    }
}
