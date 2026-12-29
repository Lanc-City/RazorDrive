package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.MAX_RECENT_DESTINATIONS
import com.razor.drive.model.PlaceResult
import com.razor.drive.model.PlaceType
import com.razor.drive.model.mergeRecent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceResultCodecTest {

    private val place = PlaceResult(
        id = "p1",
        name = "Blue Bottle",
        subtitle = "115 Sansome Street, San Francisco",
        coordinate = GeoPoint(37.7955, -122.4019),
        type = PlaceType.FOOD,
        distanceMiles = 1.7,
    )

    @Test
    fun encodeDecode_roundTripsAllFields() {
        val decoded = PlaceResultCodec.decode(PlaceResultCodec.encode(place))
        assertEquals(place, decoded)
    }

    @Test
    fun encodeDecode_keepsPlacesWithoutDistanceOrSubtitle() {
        val minimal = PlaceResult(
            id = "p2",
            name = "Parking",
            subtitle = "",
            coordinate = GeoPoint(37.78, -122.41),
            type = PlaceType.PLACE,
            distanceMiles = null,
        )
        val decoded = PlaceResultCodec.decode(PlaceResultCodec.encode(minimal))
        assertEquals(minimal, decoded)
    }

    @Test
    fun decode_returnsNullForMissingOrCorruptText() {
        assertNull(PlaceResultCodec.decode(null))
        assertNull(PlaceResultCodec.decode(""))
        assertNull(PlaceResultCodec.decode("not json"))
        assertNull(PlaceResultCodec.decode("""{"id":"p1"}"""))
        assertNull(PlaceResultCodec.decode("""{"id":"","name":"X","latitude":1.0,"longitude":2.0}"""))
        assertNull(PlaceResultCodec.decode("""{"id":"p1","name":"X","latitude":999.0,"longitude":2.0}"""))
        assertNull(PlaceResultCodec.decode("""{"id":"p1","name":"X","latitude":"north","longitude":2.0}"""))
        assertNull(PlaceResultCodec.decode("[]"))
    }

    @Test
    fun decode_unknownTypeFallsBackToPlace() {
        val decoded = PlaceResultCodec.decode(
            """{"id":"p1","name":"Spot","subtitle":"","latitude":37.7,"longitude":-122.4,"type":"FUTURE_TYPE"}""",
        )!!
        assertEquals(PlaceType.PLACE, decoded.type)
        assertNull(decoded.distanceMiles)
    }

    @Test
    fun encodeDecodeList_roundTripsAndSkipsUnreadableEntries() {
        val second = place.copy(id = "p2", name = "Ferry Building", distanceMiles = null)
        val encoded = PlaceResultCodec.encodeList(listOf(place, second))
        assertEquals(listOf(place, second), PlaceResultCodec.decodeList(encoded))

        assertEquals(emptyList<PlaceResult>(), PlaceResultCodec.decodeList(null))
        assertEquals(emptyList<PlaceResult>(), PlaceResultCodec.decodeList(""))
        assertEquals(emptyList<PlaceResult>(), PlaceResultCodec.decodeList("not json"))
        assertEquals(emptyList<PlaceResult>(), PlaceResultCodec.decodeList("{}"))
        val mixed = """["not json", ${quote(PlaceResultCodec.encode(place))}, "{\"id\":\"bad\"}"]"""
        assertEquals(listOf(place), PlaceResultCodec.decodeList(mixed))
    }

    @Test
    fun mergeRecent_movesExistingPlaceToTopAndKeepsNewestFirst() {
        val a = place.copy(id = "a")
        val b = place.copy(id = "b")
        val c = place.copy(id = "c")

        assertEquals(listOf(c, a, b), mergeRecent(listOf(a, b), c))
        assertEquals(listOf(b, a, c), mergeRecent(listOf(a, b, c), b))
        assertEquals(listOf(a), mergeRecent(emptyList(), a))
    }

    @Test
    fun mergeRecent_capsTheListAtMaxRecentDestinations() {
        val places = (1..MAX_RECENT_DESTINATIONS).map { index -> place.copy(id = "p$index") }
        val newest = place.copy(id = "new")
        val merged = mergeRecent(places, newest)
        assertEquals(MAX_RECENT_DESTINATIONS, merged.size)
        assertEquals("new", merged.first().id)
        assertTrue(merged.none { it.id == "p$MAX_RECENT_DESTINATIONS" })
        assertEquals(11, mergeRecent(places, newest, maxEntries = 20).size)
    }

    private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
}
