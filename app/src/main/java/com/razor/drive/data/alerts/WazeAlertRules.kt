package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import java.util.Locale

/** Maps Waze report types to RazorDrive alert categories. */
object WazeAlertRules {

    /**
     * Maps the text types of the Waze live-map feed, for example `POLICE`, `ACCIDENT`, or `HAZARD`.
     * Closure types, subtypes, and explicit closure flags win over every other rule, so a
     * construction-caused closure or a closure with a new subtype stays a closure. A police
     * report with a mobile camera (`POLICE_WITH_MOBILE_CAMERA`) becomes a speed camera alert, so
     * the Police and speed traps switch still controls it. Unknown types and plain traffic jams
     * (parsed separately as jam lines) return null.
     */
    fun categoryFor(
        type: String?,
        subtype: String?,
        closureFlag: Boolean = false,
    ): RoadAlertCategory? {
        val t = type.orEmpty().trim().uppercase(Locale.US)
        val s = subtype.orEmpty().trim().uppercase(Locale.US)
        val joined = "$t $s"
        if (isRoadClosure(t, s, closureFlag)) return RoadAlertCategory.CLOSURE
        if (isMobilePoliceCameraToken(normalizeToken(type), normalizeToken(subtype))) {
            return RoadAlertCategory.SPEED_CAMERA
        }
        return when {
            joined.contains("REDLIGHT") || joined.contains("RED_LIGHT") -> RoadAlertCategory.SPEED_CAMERA
            joined.contains("SPEEDCAMERA") || joined.contains("SPEED_CAMERA") -> RoadAlertCategory.SPEED_CAMERA
            t.contains("POLICE") -> RoadAlertCategory.POLICE
            t.contains("ACCIDENT") || t.contains("CRASH") -> RoadAlertCategory.CRASH
            t.contains("CONSTRUCTION") || t.contains("ROADWORK") ||
                s.contains("CONSTRUCTION") || s.contains("ROADWORK") -> RoadAlertCategory.ROADWORKS
            t.contains("WEATHER") || s.contains("WEATHER") ||
                s.startsWith("BAD_WEATHER") || s == "HAZARD_ON_ROAD_ICE" -> RoadAlertCategory.HAZARD
            t.contains("HAZARD") || s.contains("HAZARD") -> RoadAlertCategory.HAZARD
            else -> null
        }
    }

    /**
     * True when a text type, subtype, or explicit flag identifies a road closure. The check runs
     * before construction and hazard rules, and does not depend on recognizing a subtype.
     */
    fun isRoadClosure(
        type: String?,
        subtype: String?,
        closureFlag: Boolean = false,
    ): Boolean {
        if (closureFlag) return true
        return isClosureToken(normalizeToken(type)) || isClosureToken(normalizeToken(subtype))
    }

    /**
     * Maps the numeric report types sent by Waze app servers.
     * Weather hazards and ice fall under hazards, construction hazards under roadworks. A police
     * report with mobile camera subtype 203 becomes a speed camera alert. Road-closure type and
     * subtype ids always map to closures, even with an unknown partner id.
     */
    fun categoryForIds(typeId: Int, subtypeId: Int): RoadAlertCategory? {
        if (isRoadClosureId(typeId, subtypeId)) return RoadAlertCategory.CLOSURE
        return when (typeId) {
            TYPE_POLICE -> if (subtypeId == SUBTYPE_POLICE_MOBILE_CAMERA) {
                RoadAlertCategory.SPEED_CAMERA
            } else {
                RoadAlertCategory.POLICE
            }
            TYPE_ACCIDENT -> RoadAlertCategory.CRASH
            TYPE_CONSTRUCTION -> RoadAlertCategory.ROADWORKS
            TYPE_HAZARD, TYPE_WEATHER_HAZARD, TYPE_HAZARD_ALT -> if (subtypeId == SUBTYPE_CONSTRUCTION) {
                RoadAlertCategory.ROADWORKS
            } else {
                RoadAlertCategory.HAZARD
            }
            else -> null
        }
    }

    /**
     * Maps Waze subtype text to a more specific [RoadAlertSubtype]. A police report with a mobile
     * camera, such as `POLICE_WITH_MOBILE_CAMERA`, maps to
     * [RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA] and stays under the Police and speed traps
     * switch. Stopped-car hazard subtypes such as `HAZARD_ON_SHOULDER_CAR_STOPPED` and
     * `HAZARD_ON_ROAD_CAR_STOPPED` map to [RoadAlertSubtype.CAR_STOPPED] and stay under Hazards.
     */
    fun subtypeFor(type: String?, subtype: String?): RoadAlertSubtype {
        val t = normalizeToken(type)
        val s = normalizeToken(subtype)
        if (isMobilePoliceCameraToken(t, s)) return RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA
        if (!t.contains("HAZARD") && !s.contains("HAZARD")) return RoadAlertSubtype.NONE
        return if (isStoppedCarToken(s)) {
            RoadAlertSubtype.CAR_STOPPED
        } else {
            RoadAlertSubtype.NONE
        }
    }

    /**
     * Maps Waze numeric subtype ids to a more specific [RoadAlertSubtype]. Police type 2 with
     * subtype 203 (`POLICE_WITH_MOBILE_CAMERA`) maps to
     * [RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA]. Stopped-car hazards are 607
     * (`HAZARD_ON_SHOULDER_CAR_STOPPED`) and 624 (`HAZARD_ON_ROAD_CAR_STOPPED`).
     */
    fun subtypeForIds(typeId: Int, subtypeId: Int): RoadAlertSubtype {
        if (typeId == TYPE_POLICE && subtypeId == SUBTYPE_POLICE_MOBILE_CAMERA) {
            return RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA
        }
        if (typeId != TYPE_HAZARD && typeId != TYPE_WEATHER_HAZARD && typeId != TYPE_HAZARD_ALT) {
            return RoadAlertSubtype.NONE
        }
        return when (subtypeId) {
            SUBTYPE_HAZARD_ON_SHOULDER_CAR_STOPPED,
            SUBTYPE_HAZARD_ON_ROAD_CAR_STOPPED,
            -> RoadAlertSubtype.CAR_STOPPED
            else -> RoadAlertSubtype.NONE
        }
    }

    /** True when the numeric type or subtype identifies a road closure. */
    fun isRoadClosureId(typeId: Int, subtypeId: Int): Boolean =
        typeId == TYPE_ROAD_CLOSED || typeId == TYPE_ROAD_CLOSED_ALT ||
            subtypeId in CLOSURE_SUBTYPE_ID_START..CLOSURE_SUBTYPE_ID_END

    /** True when a Waze `AddRoadInfo` type code marks a closed or blocked road. */
    fun isRoadInfoClosure(typeCode: Int?): Boolean = typeCode == ROAD_INFO_CLOSURE_TYPE

    private fun normalizeToken(value: String?): String =
        value.orEmpty().uppercase(Locale.US).filter { it.isLetterOrDigit() }

    private fun isMobilePoliceCameraToken(typeToken: String, subtypeToken: String): Boolean =
        subtypeToken.contains("MOBILECAMERA") ||
            ((subtypeToken.contains("POLICE") || typeToken.contains("POLICE")) &&
                subtypeToken.contains("MOBILE") &&
                subtypeToken.contains("CAMERA"))

    private fun isStoppedCarToken(value: String): Boolean =
        value.contains("CARSTOPPED") ||
            value.contains("STOPPEDCAR") ||
            (value.contains("CAR") && value.contains("STOPPED"))

    private fun isClosureToken(value: String): Boolean =
        value.contains("ROADCLOSED") ||
            value.contains("ROADCLOSE") ||
            value.contains("ROADCLOSURE") ||
            value.contains("CLOSEDROAD") ||
            value.contains("CLOSURE") ||
            value == "BLOCKED" ||
            value == "ROADBLOCK"

    /** `AddRoadInfo` type 5 is a closed or blocked road (including contraflow closures). */
    const val ROAD_INFO_CLOSURE_TYPE = 5

    private const val TYPE_POLICE = 2
    private const val TYPE_ACCIDENT = 3
    private const val TYPE_HAZARD = 6
    private const val TYPE_CONSTRUCTION = 8
    private const val TYPE_ROAD_CLOSED = 13
    private const val TYPE_ROAD_CLOSED_ALT = 14
    private const val TYPE_WEATHER_HAZARD = 100
    private const val TYPE_HAZARD_ALT = 101
    private const val SUBTYPE_POLICE_MOBILE_CAMERA = 203
    private const val SUBTYPE_HAZARD_ON_SHOULDER_CAR_STOPPED = 607
    private const val SUBTYPE_CONSTRUCTION = 623
    private const val SUBTYPE_HAZARD_ON_ROAD_CAR_STOPPED = 624
    private const val CLOSURE_SUBTYPE_ID_START = 1300
    private const val CLOSURE_SUBTYPE_ID_END = 1399
}

/** Picks the Waze live-map regional server for a position. */
object WazeShardRouter {
    const val NORTH_AMERICA = "na"
    const val ISRAEL = "il"
    const val REST_OF_WORLD = "row"

    fun shardFor(point: GeoPoint): String = when {
        point.latitude in 29.0..34.0 && point.longitude in 34.0..36.5 -> ISRAEL
        point.latitude in 7.0..83.5 && point.longitude in -170.0..-50.0 -> NORTH_AMERICA
        else -> REST_OF_WORLD
    }
}
