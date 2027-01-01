package com.razor.drive.ui.map

import androidx.annotation.DrawableRes
import androidx.compose.runtime.Immutable
import com.razor.drive.R
import com.razor.drive.model.DeFlockCamera
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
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

/** Category whose color and alert switch apply to [subtype], or null for no subtype. */
fun alertCategoryForSubtype(subtype: RoadAlertSubtype): RoadAlertCategory? = when (subtype) {
    RoadAlertSubtype.NONE -> null
    RoadAlertSubtype.CAR_STOPPED -> RoadAlertCategory.HAZARD
    RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA -> RoadAlertCategory.SPEED_CAMERA
}

/** Vector glyph drawn inside the pin of [category], using [subtype] for a specific hazard. */
@DrawableRes
fun alertPinIconRes(
    category: RoadAlertCategory,
    subtype: RoadAlertSubtype = RoadAlertSubtype.NONE,
): Int = when (subtype) {
    RoadAlertSubtype.CAR_STOPPED -> R.drawable.ic_car_shoulder
    RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA -> R.drawable.ic_speed_camera
    RoadAlertSubtype.NONE -> when (category) {
        RoadAlertCategory.POLICE -> R.drawable.ic_police
        RoadAlertCategory.SPEED_CAMERA -> R.drawable.ic_speed_camera
        RoadAlertCategory.CRASH -> R.drawable.ic_crash
        RoadAlertCategory.HAZARD -> R.drawable.ic_hazard
        RoadAlertCategory.ROADWORKS -> R.drawable.ic_construction
        RoadAlertCategory.CLOSURE -> R.drawable.ic_road_closed
        RoadAlertCategory.TRAFFIC_JAM -> R.drawable.ic_traffic_jam
    }
}

/** Name of the pin bitmap registered on the MapLibre style for [category] and [subtype]. */
fun alertIconId(
    category: RoadAlertCategory,
    subtype: RoadAlertSubtype = RoadAlertSubtype.NONE,
): String = when (subtype) {
    RoadAlertSubtype.CAR_STOPPED -> "razor-alert-icon-car-stopped"
    RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA -> "razor-alert-icon-mobile-police-camera"
    RoadAlertSubtype.NONE -> "razor-alert-icon-${category.name.lowercase()}"
}

/** Color of a traffic jam with [level] from 0 (light) to 5 (stopped), as ARGB. */
fun jamColorArgb(level: Int): Int = when {
    level >= 5 -> 0xFF991B1B.toInt()
    level == 4 -> 0xFFDC2626.toInt()
    level == 3 -> 0xFFEF4444.toInt()
    level == 2 -> 0xFFF97316.toInt()
    else -> 0xFFF59E0B.toInt()
}

/** Fill color of DeFlock camera pins and camera clusters as ARGB. */
val deFlockPinColor: Int = 0xFF0F766E.toInt()

/** Fill color of DeFlock camera cluster badges: the same green as the camera pins. */
val deFlockClusterColor: Int = deFlockPinColor

/**
 * Fill color of a Waze alert or closure cluster badge for [category]. It matches the pin color so
 * the cluster reads as the same kind of alert even before it expands.
 */
fun alertClusterColor(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.POLICE -> 0xFF2563EB.toInt()
    RoadAlertCategory.SPEED_CAMERA -> 0xFF7C3AED.toInt()
    RoadAlertCategory.CRASH -> 0xFFDC2626.toInt()
    RoadAlertCategory.HAZARD -> 0xFFD97706.toInt()
    RoadAlertCategory.ROADWORKS -> 0xFFEA580C.toInt()
    RoadAlertCategory.CLOSURE -> 0xFFB91C1C.toInt()
    RoadAlertCategory.TRAFFIC_JAM -> 0xFFEA580C.toInt()
}

/**
 * Priority of [category] inside a mixed cluster. A cluster takes the color and priority of its
 * highest value category, so road closures stay red and crashes outrank smaller reports.
 */
fun alertClusterPriority(category: RoadAlertCategory): Int = when (category) {
    RoadAlertCategory.CLOSURE -> 6
    RoadAlertCategory.CRASH -> 5
    RoadAlertCategory.HAZARD -> 4
    RoadAlertCategory.ROADWORKS -> 3
    RoadAlertCategory.POLICE -> 2
    RoadAlertCategory.SPEED_CAMERA -> 1
    RoadAlertCategory.TRAFFIC_JAM -> 0
}

/** Vector glyph drawn inside a DeFlock camera pin. */
@DrawableRes
fun deFlockPinIconRes(): Int = R.drawable.ic_deflock_camera

/** Line color of a traffic jam with [level] from 0 (light) to 5 (stopped), as "#RRGGBB". */
fun jamColorHex(level: Int): String = String.format("#%06X", 0xFFFFFF and jamColorArgb(level))

/** GeoJSON property keys shared by the alert overlay features and layers. */
internal const val PROP_CATEGORY = "category"
internal const val PROP_ID = "id"
internal const val PROP_ALERT_ICON = "alertIcon"
internal const val PROP_JAM_COLOR = "color"

/** Property MapLibre adds to a cluster feature with the number of grouped markers. */
internal const val PROP_POINT_COUNT = "point_count"

/** Cluster property that holds the highest [alertClusterPriority] of the grouped markers. */
internal const val PROP_CLUSTER_PRIORITY = "clusterPriority"

/** Cluster settings for the live marker sources: modest grouping that expands at street zoom. */
internal const val CLUSTER_RADIUS = 45
internal const val CLUSTER_MAX_ZOOM = 14
internal const val CLUSTER_MIN_POINTS = 2

/**
 * Zoom the camera should move to when a cluster is tapped. It uses the cluster expansion zoom
 * when known, always moves in by at least one zoom level, and never passes [maxZoom].
 */
internal fun clusterTargetZoom(currentZoom: Double, expansionZoom: Int?, maxZoom: Double): Double {
    val expansion = expansionZoom?.toDouble() ?: (currentZoom + CLUSTER_FALLBACK_ZOOM_STEP)
    return maxOf(currentZoom + MIN_CLUSTER_ZOOM_STEP, expansion).coerceAtMost(maxZoom)
}

private const val MIN_CLUSTER_ZOOM_STEP = 1.0
private const val CLUSTER_FALLBACK_ZOOM_STEP = 2.0

/** Category string stored on every closure feature and matched by the closure layers. */
internal val CLOSURE_FEATURE_TYPE: String = RoadAlertCategory.CLOSURE.name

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

/** True when this closure has at least two valid points and can be drawn as a LineString. */
internal fun RoadAlert.isDrawableClosureLine(): Boolean =
    category == RoadAlertCategory.CLOSURE &&
        points.size >= 2 &&
        points.all { point ->
            point.latitude in -90.0..90.0 && point.longitude in -180.0..180.0
        }

/** Number of closure bars that [closureLineFeatureCollection] draws for [alerts]. */
internal fun closureLineCount(alerts: List<RoadAlert>): Int =
    alerts.count { it.isDrawableClosureLine() }

/**
 * Builds a GeoJSON FeatureCollection with one LineString feature per drawable road closure in
 * [alerts]. Coordinates use [longitude, latitude] order. Each feature carries its id and the
 * closure category so taps resolve to the closure and the closure layers filter on the type.
 */
internal fun closureLineFeatureCollection(alerts: List<RoadAlert>): String =
    FeatureCollection.fromFeatures(
        alerts.filter { it.isDrawableClosureLine() }.map { alert ->
            Feature.fromGeometry(
                LineString.fromLngLats(
                    alert.points.map { point -> Point.fromLngLat(point.longitude, point.latitude) },
                ),
            ).apply {
                addStringProperty(PROP_CATEGORY, CLOSURE_FEATURE_TYPE)
                addStringProperty(PROP_ID, alert.id)
            }
        },
    ).toJson()

/**
 * Builds the alert marker FeatureCollection. Normal reports get one pin at their location. A
 * closure with a polyline gets a barricade pin at each end of the closed stretch, so both ends
 * stay visible even when one end is outside the view.
 */
internal fun alertFeatureCollection(alerts: List<RoadAlert>): String =
    FeatureCollection.fromFeatures(
        alerts.flatMap { alert ->
            alert.pinPoints().map { point ->
                Feature.fromGeometry(Point.fromLngLat(point.longitude, point.latitude)).apply {
                    addStringProperty(PROP_CATEGORY, alert.category.name)
                    addStringProperty(PROP_ID, alert.id)
                    addStringProperty(PROP_ALERT_ICON, alertIconId(alert.category, alert.subtype))
                }
            }
        },
    ).toJson()

/** Pin positions for [this] alert: one point for pins, and both ends for a closure line. */
private fun RoadAlert.pinPoints(): List<GeoPoint> {
    if (!isDrawableClosureLine()) return listOf(location)
    val first = points.first()
    val last = points.last()
    return if (first == last) listOf(first) else listOf(first, last)
}
