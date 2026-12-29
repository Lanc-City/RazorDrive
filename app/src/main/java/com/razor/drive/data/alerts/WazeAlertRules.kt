package com.razor.drive.data.alerts

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import java.util.Locale

/** Maps Waze report types to RazorDrive alert categories. */
object WazeAlertRules {

    /**
     * Maps the text types of the Waze live-map feed, for example `POLICE`, `ACCIDENT`, or `HAZARD`.
     * Unknown types and plain traffic jams (parsed separately as jam lines) return null.
     */
    fun categoryFor(type: String?, subtype: String?): RoadAlertCategory? {
        val t = type.orEmpty().trim().uppercase(Locale.US)
        val s = subtype.orEmpty().trim().uppercase(Locale.US)
        val joined = "$t $s"
        return when {
            joined.contains("REDLIGHT") || joined.contains("RED_LIGHT") -> RoadAlertCategory.SPEED_CAMERA
            joined.contains("SPEEDCAMERA") || joined.contains("SPEED_CAMERA") -> RoadAlertCategory.SPEED_CAMERA
            t.contains("POLICE") -> RoadAlertCategory.POLICE
            t.contains("ACCIDENT") || t.contains("CRASH") -> RoadAlertCategory.CRASH
            t.contains("CONSTRUCTION") || t.contains("ROADWORK") ||
                s.contains("CONSTRUCTION") || s.contains("ROADWORK") -> RoadAlertCategory.ROADWORKS
            t.contains("ROAD_CLOSED") || t.contains("CLOSURE") -> RoadAlertCategory.CLOSURE
            t.contains("WEATHER") || s.contains("WEATHER") ||
                s.startsWith("BAD_WEATHER") || s == "HAZARD_ON_ROAD_ICE" -> RoadAlertCategory.HAZARD
            t.contains("HAZARD") || s.contains("HAZARD") -> RoadAlertCategory.HAZARD
            else -> null
        }
    }

    /**
     * Maps the numeric report types sent by Waze app servers.
     * Weather hazards and ice fall under hazards, construction hazards under roadworks.
     */
    fun categoryForIds(typeId: Int, subtypeId: Int): RoadAlertCategory? = when (typeId) {
        TYPE_POLICE -> if (subtypeId == SUBTYPE_POLICE_MOBILE_CAMERA) {
            RoadAlertCategory.SPEED_CAMERA
        } else {
            RoadAlertCategory.POLICE
        }
        TYPE_ACCIDENT -> RoadAlertCategory.CRASH
        TYPE_CONSTRUCTION -> RoadAlertCategory.ROADWORKS
        TYPE_ROAD_CLOSED, TYPE_ROAD_CLOSED_ALT -> RoadAlertCategory.CLOSURE
        TYPE_HAZARD, TYPE_WEATHER_HAZARD, TYPE_HAZARD_ALT -> if (subtypeId == SUBTYPE_CONSTRUCTION) {
            RoadAlertCategory.ROADWORKS
        } else {
            RoadAlertCategory.HAZARD
        }
        else -> null
    }

    private const val TYPE_POLICE = 2
    private const val TYPE_ACCIDENT = 3
    private const val TYPE_HAZARD = 6
    private const val TYPE_CONSTRUCTION = 8
    private const val TYPE_ROAD_CLOSED = 13
    private const val TYPE_ROAD_CLOSED_ALT = 14
    private const val TYPE_WEATHER_HAZARD = 100
    private const val TYPE_HAZARD_ALT = 101
    private const val SUBTYPE_POLICE_MOBILE_CAMERA = 203
    private const val SUBTYPE_CONSTRUCTION = 623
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
