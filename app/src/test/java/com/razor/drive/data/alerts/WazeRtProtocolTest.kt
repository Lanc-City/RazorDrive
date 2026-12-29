package com.razor.drive.data.alerts

import com.razor.drive.model.AlertBounds
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlertCategory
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
                publishedSeconds = 1_700_000_000,
            ),
        )

        val alert = WazeRtParser.parse(data).alerts.single()

        assertEquals("uuid-1", alert.id)
        assertEquals(RoadAlertCategory.POLICE, alert.category)
        assertEquals(37.7749, alert.location.latitude, 1e-6)
        assertEquals(-122.4194, alert.location.longitude, 1e-6)
        assertEquals("Speed trap", alert.description)
        assertEquals("Market Street", alert.roadName)
        assertEquals(1_700_000_000_000L, alert.reportedAtMillis)
    }

    @Test
    fun parse_missingUuidAndTime_fallBackToNumericIdAndNullTime() {
        val data = batch(alertElement(numericId = 77, typeId = 6, subtypeId = 623, longitude = -122.4, latitude = 37.77))

        val alert = WazeRtParser.parse(data).alerts.single()

        assertEquals("rt77", alert.id)
        assertEquals(RoadAlertCategory.ROADWORKS, alert.category)
        assertNull(alert.roadName)
        assertNull(alert.description)
        assertNull(alert.reportedAtMillis)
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

        val bounds = AlertBounds(north = 37.8, south = 37.7, west = -122.5, east = -122.4)

        assertEquals(
            "MapDisplayed,-122.500000,37.800000,-122.400000,37.800000,-122.400000,37.700000,-122.500000,37.700000," +
                "-122.450000,37.750000,67186,-122.500000,37.800000,-122.400000,37.800000,-122.400000,37.700000,-122.500000,37.700000",
            WazeRtMessages.mapDisplayedLine(bounds),
        )
    }

    private fun batch(vararg elements: ByteArray): ByteArray =
        ProtoWriter().apply { elements.forEach { writeBytes(1001, it) } }.bytes

    private fun alertElement(
        numericId: Long = 0,
        uuid: String? = null,
        typeId: Int,
        subtypeId: Int,
        longitude: Double,
        latitude: Double,
        description: String? = null,
        street: String? = null,
        publishedSeconds: Long? = null,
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
            if (street != null) {
                writeBytes(8, ProtoWriter().apply { writeString(2, street) }.bytes)
            }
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
