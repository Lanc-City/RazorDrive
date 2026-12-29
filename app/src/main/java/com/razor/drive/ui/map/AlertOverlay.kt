package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam

/**
 * Everything the map needs to draw live road reports.
 *
 * @property alerts Reports drawn as category pins, already filtered by the alert switches.
 * @property trafficJams Traffic jam lines, already filtered by the alert switches.
 * @property cameras DeFlock license plate reader pins, already filtered by the DeFlock switch.
 */
@Immutable
data class AlertOverlayState(
    val alerts: List<RoadAlert>,
    val trafficJams: List<TrafficJam>,
    val cameras: List<DeFlockCamera> = emptyList(),
)

/** Marker categories drawn as pins. Traffic jams are drawn as colored lines instead. */
val markerAlertCategories: List<RoadAlertCategory> = listOf(
    RoadAlertCategory.POLICE,
    RoadAlertCategory.SPEED_CAMERA,
    RoadAlertCategory.CRASH,
    RoadAlertCategory.HAZARD,
    RoadAlertCategory.ROADWORKS,
    RoadAlertCategory.CLOSURE,
)

/** Fill color of one category pin as ARGB. */
fun alertPinColor(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.POLICE -> 0xFF2563EB.toInt()
    RoadAlertCategory.SPEED_CAMERA -> 0xFF7C3AED.toInt()
    RoadAlertCategory.CRASH -> 0xFFDC2626.toInt()
    RoadAlertCategory.HAZARD -> 0xFFD97706.toInt()
    RoadAlertCategory.ROADWORKS -> 0xFFEA580C.toInt()
    RoadAlertCategory.CLOSURE -> 0xFFB91C1C.toInt()
    RoadAlertCategory.TRAFFIC_JAM -> 0xFFEA580C.toInt()
}

/** Vector glyph drawn inside the pin of [category]. */
@DrawableRes
fun alertPinIconRes(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.POLICE -> R.drawable.ic_police
    RoadAlertCategory.SPEED_CAMERA -> R.drawable.ic_speed_camera
    RoadAlertCategory.CRASH -> R.drawable.ic_crash
    RoadAlertCategory.HAZARD -> R.drawable.ic_hazard
    RoadAlertCategory.ROADWORKS -> R.drawable.ic_construction
    RoadAlertCategory.CLOSURE -> R.drawable.ic_hazard
    RoadAlertCategory.TRAFFIC_JAM -> R.drawable.ic_traffic_jam
}

/** Name of the pin bitmap registered on the MapLibre style for [category]. */
fun alertIconId(category: RoadAlertCategory): String = "razor-alert-icon-${category.name.lowercase()}"

/** Color of a traffic jam with [level] from 0 (light) to 5 (stopped), as ARGB. */
fun jamColorArgb(level: Int): Int = when {
    level >= 5 -> 0xFF991B1B.toInt()
    level == 4 -> 0xFFDC2626.toInt()
    level == 3 -> 0xFFEF4444.toInt()
    level == 2 -> 0xFFF97316.toInt()
    else -> 0xFFF59E0B.toInt()
}

/** Fill color of DeFlock camera pins as ARGB. */
val deFlockPinColor: Int = 0xFF0F766E.toInt()

/** Vector glyph drawn inside a DeFlock camera pin. */
@DrawableRes
fun deFlockPinIconRes(): Int = R.drawable.ic_deflock_camera

/** Line color of a traffic jam with [level] from 0 (light) to 5 (stopped), as "#RRGGBB". */
fun jamColorHex(level: Int): String = String.format("#%06X", 0xFFFFFF and jamColorArgb(level))
