package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.TrafficJam
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

/**
 * Everything the map needs to draw live road reports.
 *
 * @property alerts Reports drawn as category pins, already filtered by the alert switches.
 * @property trafficJams Traffic jam lines, already filtered by the alert switches.
 * @property cameras DeFlock license plate reader pins, already filtered by the DeFlock switch.
 * @property liveWazeReportsEnabled True while the live Waze reports toggle is on. Off hides pins
 *   and jam lines at once.
 * @property trafficJamsEnabled True while the "Traffic jams" toggle is on. Off hides jam lines at
 *   once without waiting for the next poll.
 */
@Immutable
data class AlertOverlayState(
    val alerts: List<RoadAlert>,
    val trafficJams: List<TrafficJam>,
    val cameras: List<DeFlockCamera> = emptyList(),
    val liveWazeReportsEnabled: Boolean = true,
    val trafficJamsEnabled: Boolean = true,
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

/** GeoJSON property keys shared by the alert overlay features and layers. */
internal const val PROP_CATEGORY = "category"
internal const val PROP_ID = "id"
internal const val PROP_JAM_COLOR = "color"

/** True when this jam has at least two valid points and can be drawn as a LineString. */
internal fun TrafficJam.isDrawableOnMap(): Boolean =
    points.size >= 2 && points.all { point ->
        point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0
    }

/** Number of jam lines that [trafficJamFeatureCollection] draws for [jams]. */
internal fun trafficJamLineCount(jams: List<TrafficJam>): Int = jams.count { it.isDrawableOnMap() }

/**
 * Builds a GeoJSON FeatureCollection with one LineString feature per drawable jam in [jams].
 *
 * Coordinates use [longitude, latitude] order, as GeoJSON requires. Each feature carries its id,
 * category, and the line color for its severity level so the line layer can color it by data.
 */
internal fun trafficJamFeatureCollection(jams: List<TrafficJam>): String =
    FeatureCollection.fromFeatures(
        jams.filter { it.isDrawableOnMap() }.map { jam ->
            Feature.fromGeometry(
                LineString.fromLngLats(jam.points.map { Point.fromLngLat(it.longitude, it.latitude) }),
            ).apply {
                addStringProperty(PROP_JAM_COLOR, jamColorHex(jam.level))
                addStringProperty(PROP_CATEGORY, RoadAlertCategory.TRAFFIC_JAM.name)
                addStringProperty(PROP_ID, jam.id)
            }
        },
    ).toJson()
