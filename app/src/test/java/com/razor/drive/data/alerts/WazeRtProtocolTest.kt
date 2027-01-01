package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import java.util.Base64
import kotlin.math.roundToLong
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WazeRtProtocolTest {

    @Test
    fun parse_readsRegistrationLoginRemovalAndErrors() {
        val registeredElement = ProtoWriter().apply {
            writeBytes(2220, ProtoWriter().apply {
                writeString(1, "user-1")
                writeString(2, "pass-1")
            }.bytes)
        }.bytes
        val loginElement = ProtoWriter().apply {
            val session = ProtoWriter().apply {
                writeVarint(1, 4242L)
                writeString(3, "secret-1")
            }
            writeBytes(2745, ProtoWriter().apply { writeBytes(1, session.bytes) }.bytes)
        }.bytes
        val removalElement = ProtoWriter().apply { writeString(2001, "RmAlert,rt77") }.bytes
        val errorElement = ProtoWriter().apply {
            writeBytes(2003, ProtoWriter().apply {
                writeVarint(10101, 401)
                writeString(10102, "Relogin required")
            }.bytes)
        }.bytes

        val batch = WazeRtParser.parse(batch(registeredElement, loginElement, removalElement, errorElement))

        assertEquals("user-1" to "pass-1", batch.registered)
        assertEquals(RtSession(4242L, "secret-1"), batch.session)
        assertEquals(listOf("rt77"), batch.removedAlertIds)
        assertEquals(listOf(RtError(401, "Relogin required")), batch.errors)
        assertNull(batch.loginErrorType)
    }

    @Test
    fun parse_readsFailedLoginType() {
        val failureElement = ProtoWriter().apply {
            val failure = ProtoWriter().apply { writeVarint(2, 7) }
            writeBytes(2745, ProtoWriter().apply { writeBytes(2, failure.bytes) }.bytes)
        }.bytes

        val batch = WazeRtParser.parse(batch(failureElement))

        assertNull(batch.session)
        assertEquals(7, batch.loginErrorType)
    }

    @Test
    fun parse_readsAlertFieldsAndSignedCoordinates() {
        val data = batch(
            alertElement(
                numericId = 77,
                uuid = "uuid-1",
                typeId = 2,
                subtypeId = 202,
                longitude = -122.4194,
                latitude = 37.7749,
                description = "Speed trap",
                street = "Market Street",
                city = "San Francisco",
                reporter = "wazer_1",
                publishedSeconds = 1_700_000_000,
                thumbsUpCount = 14,
            ),
        )

        val batch = WazeRtParser.parse(data)
        val alert = batch.alerts.single()

        assertEquals("uuid-1", alert.id)
        assertEquals("the numeric Waze id is kept for thumbs-up", mapOf("uuid-1" to 77L), batch.alertNumericIds)
        assertEquals(RoadAlertCategory.POLICE, alert.category)
        assertEquals(37.7749, alert.location.latitude, 1e-6)
        assertEquals(-122.4194, alert.location.longitude, 1e-6)
        assertEquals("Speed trap", alert.description)
        assertEquals("Market Street", alert.roadName)
        assertEquals("San Francisco", alert.context)
        assertEquals("wazer_1", alert.reporter)
        assertEquals(1_700_000_000_000L, alert.reportedAtMillis)
        assertEquals(14, alert.thumbsUpCount)
    }

    @Test
    fun parse_missingUuidAndTime_fallBackToNumericIdAndNullTime() {
        val data = batch(alertElement(numericId = 77, typeId = 6, subtypeId = 623, longitude = -122.4, latitude = 37.77))

        val batch = WazeRtParser.parse(data)
        val alert = batch.alerts.single()

        assertEquals("rt77", alert.id)
        assertEquals(mapOf("rt77" to 77L), batch.alertNumericIds)
        assertEquals(RoadAlertCategory.ROADWORKS, alert.category)
        assertNull(alert.roadName)
        assertNull(alert.description)
        assertNull(alert.reportedAtMillis)
        assertEquals("a missing thumbs-up field defaults to zero", 0, alert.thumbsUpCount)
    }

    @Test
    fun parse_mapsStoppedCarHazardSubtypeIds() {
        val data = batch(
            alertElement(numericId = 607, uuid = "car-shoulder", typeId = 6, subtypeId = 607, longitude = -76.73, latitude = 39.96),
            alertElement(numericId = 608, uuid = "car-road", typeId = 6, subtypeId = 624, longitude = -76.72, latitude = 39.97),
            alertElement(numericId = 609, uuid = "weather-car", typeId = 100, subtypeId = 624, longitude = -76.71, latitude = 39.98),
            alertElement(numericId = 610, uuid = "generic", typeId = 6, subtypeId = 605, longitude = -76.70, latitude = 39.99),
        )

        val alerts = WazeRtParser.parse(data).alerts

        assertEquals(4, alerts.size)
        assertTrue(alerts.all { it.category == RoadAlertCategory.HAZARD })
        assertEquals(listOf("car-shoulder", "car-road", "weather-car", "generic"), alerts.map { it.id })
        assertEquals(
            listOf(
                RoadAlertSubtype.CAR_STOPPED,
                RoadAlertSubtype.CAR_STOPPED,
                RoadAlertSubtype.CAR_STOPPED,
                RoadAlertSubtype.NONE,
            ),
            alerts.map { it.subtype },
        )
    }

    @Test
    fun parse_mapsMobilePoliceCameraSubtypeIds() {
        val data = batch(
            alertElement(numericId = 203, uuid = "mobile-camera", typeId = 2, subtypeId = 203, longitude = -76.73, latitude = 39.42),
            alertElement(numericId = 202, uuid = "police-hiding", typeId = 2, subtypeId = 202, longitude = -76.73, latitude = 39.43),
        )

        val alerts = WazeRtParser.parse(data).alerts

        assertEquals(listOf("mobile-camera", "police-hiding"), alerts.map { it.id })
        assertEquals(RoadAlertCategory.SPEED_CAMERA, alerts[0].category)
        assertEquals(RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA, alerts[0].subtype)
        assertEquals(RoadAlertCategory.POLICE, alerts[1].category)
        assertEquals("plain police reports keep no subtype", RoadAlertSubtype.NONE, alerts[1].subtype)
    }

    @Test
    fun parse_skipsInvalidCoordinatesUnknownTypesAndGarbage() {
        val data = batch(
            alertElement(typeId = 99, subtypeId = 0, longitude = -122.4, latitude = 37.77),
            alertElement(typeId = 2, subtypeId = 201, longitude = -122.4, latitude = 95.0),
            alertElement(typeId = 2, subtypeId = 201, longitude = 200.0, latitude = 37.0),
        )

        assertTrue(WazeRtParser.parse(data).alerts.isEmpty())
        assertTrue(WazeRtParser.parse(byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xFF.toByte())).alerts.isEmpty())
        assertTrue(WazeRtParser.parse(ByteArray(0)).alerts.isEmpty())
    }

    @Test
    fun parse_readsRoadInfoTrafficGeometryAndRemovals() {
        val data = batch(
            command("AddRoadInfo,1684431338,59,3,0,1st Ave,Manhattan,,E 79th St,F,F,0,0,13,0,-1,T,-1,-1,-1,-1,F,0,64,971,,-1,1"),
            command("RoadInfoGeom,1684431338,4,-73960150,40762115,5576,7640"),
            command("AddRoadInfo,200,55,2,0,Odd Coords,Queens,,Main St,F,F"),
            command("RoadInfoGeom,200,3,-73960150,40762115,5576,7640"),
            command("AddRoadInfo,300,55,7,0,Bad Type,Queens,,Main St,F,F"),
            command("AddRoadInfo,400,55,2,0,Out Of Range,Queens,,Main St,F,F"),
            command("RoadInfoGeom,400,4,200000000,40762115,5576,7640"),
            command("RmRoadInfo,200"),
            command("RoadInfoSegments,1684431338,190867076,1798476911,1,93"),
        )

        val batch = WazeRtParser.parse(data)

        assertEquals(
            listOf(
                RtTrafficInfo("1684431338", 3, 5.9, "1st Ave"),
                RtTrafficInfo("200", 2, 5.5, "Odd Coords"),
                RtTrafficInfo("400", 2, 5.5, "Out Of Range"),
            ),
            batch.trafficInfos,
        )
        val geometry = batch.trafficGeometries.single()
        assertEquals("1684431338", geometry.id)
        assertEquals(2, geometry.points.size)
        assertEquals(40.762115, geometry.points[0].latitude, 1e-9)
        assertEquals(-73.960150, geometry.points[0].longitude, 1e-9)
        assertEquals(40.769755, geometry.points[1].latitude, 1e-9)
        assertEquals(-73.954574, geometry.points[1].longitude, 1e-9)
        assertEquals(listOf("200"), batch.removedTrafficIds)
        assertTrue(batch.alerts.isEmpty())
    }

    @Test
    fun trafficStore_buildsJamLinesFromInfoAndGeometryAndHonorsRemovals() {
        val store = RtTrafficStore()
        val bounds = AlertBounds(north = 40.80, south = 40.70, west = -74.05, east = -73.90)

        // Geometry can arrive before its road info; it is not a jam line until the level is known.
        store.merge(WazeRtParser.parse(batch(command("RoadInfoGeom,101,4,-73960150,40762115,5576,7640"))))
        assertTrue(store.jamsIn(bounds).isEmpty())

        store.merge(WazeRtParser.parse(batch(command("AddRoadInfo,101,59,3,0,1st Ave,Manhattan,,E 79th St,F,F"))))
        val jam = store.jamsIn(bounds).single()
        assertEquals("rtjam-101", jam.id)
        assertEquals(3, jam.level)
        assertEquals("1st Ave", jam.street)
        assertEquals(2, jam.points.size)
        assertEquals(40.762115, jam.points[0].latitude, 1e-6)
        assertEquals(-73.960150, jam.points[0].longitude, 1e-6)
        assertEquals(40.769755, jam.points[1].latitude, 1e-6)
        assertEquals(-73.954574, jam.points[1].longitude, 1e-6)

        val farAway = AlertBounds(north = 41.0, south = 40.9, west = -74.05, east = -73.90)
        assertTrue("jams outside the window are left out", store.jamsIn(farAway).isEmpty())

        store.merge(WazeRtParser.parse(batch(command("RmRoadInfo,101"))))
        assertTrue(store.jamsIn(bounds).isEmpty())
    }

    @Test
    fun roadInfoClosureType5_becomesClosureAlertAndNeverAJamLine() {
        val closureInfo = "AddRoadInfo,500,0,5,0,W College Ave,York,,Oak Ln,F,F,0,0,13,0,-1,T,-1,-1,-1,-1,F,0,64,971,,-1,1"
        val data = batch(
            command(closureInfo),
            command("RoadInfoGeom,500,4,-73960150,40762115,5576,7640"),
            command("AddRoadInfo,600,59,3,0,1st Ave,Manhattan,,E 79th St,F,F"),
            command("RoadInfoGeom,600,4,-73960150,40762115,5576,7640"),
        )

        val batch = WazeRtParser.parse(data)

        assertEquals(
            listOf(
                RtTrafficInfo("500", 5, 0.0, "W College Ave", roadClosed = true),
                RtTrafficInfo("600", 3, 5.9, "1st Ave", roadClosed = false),
            ),
            batch.trafficInfos,
        )

        val store = RtTrafficStore()
        val bounds = AlertBounds(north = 40.80, south = 40.70, west = -74.05, east = -73.90)
        store.merge(batch)

        val closure = store.closuresIn(bounds).single()
        assertEquals("rtclosure-500", closure.id)
        assertEquals(RoadAlertCategory.CLOSURE, closure.category)
        assertEquals("W College Ave", closure.roadName)
        assertEquals(GeoPoint(40.762115, -73.960150), closure.location)
        assertEquals(
            "the closure alert keeps its whole closed stretch for the closure bar",
            listOf(GeoPoint(40.762115, -73.960150), GeoPoint(40.769755, -73.954574)),
            closure.points,
        )
        assertTrue("a type 5 closure must not render as a jam line", store.jamsIn(bounds).none { it.id == "rtjam-500" })

        val jam = store.jamsIn(bounds).single()
        assertEquals("rtjam-600", jam.id)
        assertEquals("a normal traffic record must not render as a closure", 1, store.closuresIn(bounds).size)

        store.merge(WazeRtParser.parse(batch(command("RmRoadInfo,500"))))
        assertTrue("removing the closure road info removes its closure pin", store.closuresIn(bounds).isEmpty())
        assertEquals("removing a closure must not remove real jams", listOf("rtjam-600"), store.jamsIn(bounds).map { it.id })
    }

    @Test
    fun messages_encodeProtocolLines() {
        val device = RtDevice("Google", "Pixel 8", "15-SDK35", 1080, 2400)
        val helloLine = WazeRtMessages.clientHello(device, "install-1", GeoPoint(37.7749, -122.4194), 1_700_000_000_000L, "session-1")

        assertTrue(helloLine.startsWith("ProtoBase64,"))
        val hello = decodeElement(helloLine, 2184)
        assertEquals(234L, hello.first { it.number == 1 }.value)
        assertEquals("Google", hello.first { it.number == 5 }.text)
        assertEquals("install-1", hello.first { it.number == 17 }.text)

        val login = decodeElement(WazeRtMessages.loginRequestLine("user-1", "pass-1"), 2744)
        val credentials = ProtoReader.readFields(login.first { it.number == 1 }.bytes!!)!!
        assertEquals("user-1", credentials.first { it.number == 1 }.text)
        assertEquals("pass-1", credentials.first { it.number == 2 }.text)

        assertTrue(decodeElement(WazeRtMessages.registerLine(), 2219).isEmpty())
        assertTrue(decodeElement(WazeRtMessages.loginFinishLine(), 2108).isEmpty())

        val uid = ProtoReader.readFields(Base64.getDecoder().decode(WazeRtMessages.sessionHeader(RtSession(4242L, "secret-1"))))!!
        assertEquals(4242L, uid.first { it.number == 1 }.value)
        assertEquals("secret-1", uid.first { it.number == 2 }.text)
    }

    @Test
    fun messages_encodeLocationAndMapDisplayedCommands() {
        assertEquals("Location,-122.4194,37.7749", WazeRtMessages.locationLine(GeoPoint(37.7749, -122.4194)))
        assertEquals("ThumbsUp,1745", WazeRtMessages.thumbsUpLine(1745L))
        assertEquals("ReportRmAlert,1745", WazeRtMessages.notThereLine(1745L))

        val bounds = AlertBounds(north = 37.8, south = 37.7, west = -122.5, east = -122.4)

        assertEquals(
            "MapDisplayed,-122.500000,37.800000,-122.400000,37.800000,-122.400000,37.700000,-122.500000,37.700000," +
                "-122.450000,37.750000,67186,-122.500000,37.800000,-122.400000,37.800000,-122.400000,37.700000,-122.500000,37.700000",
            WazeRtMessages.mapDisplayedLine(bounds),
        )
    }

    private fun batch(vararg elements: ByteArray): ByteArray =
        ProtoWriter().apply { elements.forEach { writeBytes(1001, it) } }.bytes

    private fun command(text: String): ByteArray =
        ProtoWriter().apply { writeString(2001, text) }.bytes

    private fun alertElement(
        numericId: Long = 0,
        uuid: String? = null,
        typeId: Int,
        subtypeId: Int,
        longitude: Double,
        latitude: Double,
        description: String? = null,
        street: String? = null,
        city: String? = null,
        reporter: String? = null,
        publishedSeconds: Long? = null,
        thumbsUpCount: Int? = null,
    ): ByteArray {
        val position = ProtoWriter().apply {
            writeVarint(101, (longitude * 1_000_000.0).roundToLong())
            writeVarint(102, (latitude * 1_000_000.0).roundToLong())
        }
        val info = ProtoWriter().apply {
            writeVarint(1, typeId.toLong())
            writeVarint(2, subtypeId.toLong())
            writeBytes(3, position.bytes)
        }
        val report = ProtoWriter().apply {
            if (description != null) writeString(3, description)
            if (publishedSeconds != null) writeVarint(4, publishedSeconds)
            if (reporter != null) writeString(5, reporter)
            if (street != null || city != null) {
                writeBytes(8, ProtoWriter().apply {
                    if (street != null) writeString(2, street)
                    if (city != null) writeString(3, city)
                }.bytes)
            }
            if (thumbsUpCount != null) writeVarint(9, thumbsUpCount.toLong())
        }
        val alert = ProtoWriter().apply {
            writeVarint(1, numericId)
            writeBytes(2, info.bytes)
            writeBytes(3, report.bytes)
            if (uuid != null) writeString(6, uuid)
        }
        return ProtoWriter().apply {
            writeBytes(2708, ProtoWriter().apply { writeBytes(1, alert.bytes) }.bytes)
        }.bytes
    }

    private fun decodeElement(line: String, fieldNumber: Int): List<ProtoField> {
        val batch = ProtoReader.readFields(Base64.getDecoder().decode(line.removePrefix("ProtoBase64,")))!!
        val element = ProtoReader.readFields(batch.first { it.number == 1001 }.bytes!!)!!
        return ProtoReader.readFields(element.first { it.number == fieldNumber }.bytes!!) ?: emptyList()
    }
}
