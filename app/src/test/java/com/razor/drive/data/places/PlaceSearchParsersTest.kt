package com.razor.drive.data.places

import com.razor.drive.model.GeoPoint
import com.razor.drive.model.PlaceType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaceSearchParsersTest {

    private val bias = GeoPoint(latitude = 37.7749, longitude = -122.4194)

    @Test
    fun photonParser_readsNameSubtitleTypeAndCoordinates() {
        val body = """
            {"type":"FeatureCollection","features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[-122.4019,37.7955]},
               "properties":{"osm_id":123,"osm_type":"N","osm_key":"amenity","osm_value":"cafe",
                 "housenumber":"115","street":"Sansome Street","locality":"Financial District",
                 "city":"San Francisco","state":"California","country":"United States","name":"Blue Bottle"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[-122.4194,37.7749]},
               "properties":{"osm_key":"place","osm_value":"city","name":"San Francisco","state":"California","country":"United States"}}
            ]}
        """.trimIndent()

        val places = PhotonResponseParser.parse(body, bias)

        assertEquals(2, places.size)
        val cafe = places[0]
        assertEquals("Blue Bottle", cafe.name)
        assertEquals("115 Sansome Street, Financial District, San Francisco", cafe.subtitle)
        assertEquals(PlaceType.FOOD, cafe.type)
        assertEquals(37.7955, cafe.coordinate.latitude, 0.0)
        assertEquals(-122.4019, cafe.coordinate.longitude, 0.0)
        assertEquals("photon:N:123", cafe.id)
        assertEquals("N123", cafe.osmRef)
        assertEquals("115 Sansome Street, Financial District, San Francisco, California, United States", cafe.fullAddress)
        assertNotNull(cafe.distanceMiles)
        assertTrue(cafe.distanceMiles!! > 1.0 && cafe.distanceMiles!! < 3.0)
        assertEquals("California, United States", places[1].subtitle)
        assertEquals(PlaceType.PLACE, places[1].type)
    }

    @Test
    fun photonParser_skipsFeaturesWithoutCoordinatesAndUsesStreetWhenNameIsMissing() {
        val body = """
            {"features":[
              {"type":"Feature","geometry":{"type":"Point","coordinates":[]},"properties":{"name":"Broken"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[10.0,200.0]},"properties":{"name":"Out of range"}},
              {"type":"Feature","geometry":{"type":"Point","coordinates":[-122.4019,37.7955]},
               "properties":{"osm_type":"W","osm_id":9,"osm_key":"shop","osm_value":"bakery",
                 "housenumber":"10","street":"Market Street","city":"San Francisco","name":""}}
            ]}
        """.trimIndent()

        val places = PhotonResponseParser.parse(body, bias)

        assertEquals(1, places.size)
        val bakery = places.single()
        assertEquals("10 Market Street", bakery.name)
        assertEquals("San Francisco", bakery.subtitle)
        assertEquals(PlaceType.FOOD, bakery.type)
        assertEquals("photon:W:9", bakery.id)
    }

    @Test
    fun photonParser_emptyCollection_returnsEmptyList() {
        assertTrue(PhotonResponseParser.parse("""{"type":"FeatureCollection","features":[]}""", bias).isEmpty())
    }

    @Test
    fun nominatimParser_readsNameSubtitleTypeAndCoordinates() {
        val body = """
            [
              {"place_id":42,"lat":"37.7955","lon":"-122.4019","category":"amenity","type":"cafe",
               "name":"Blue Bottle Coffee","display_name":"Blue Bottle Coffee, 1, Ferry Building, San Francisco, California, 94111, United States",
               "address":{"amenity":"Blue Bottle Coffee","house_number":"1","road":"Ferry Building","city":"San Francisco","state":"California","country":"United States","country_code":"us"}}
            ]
        """.trimIndent()

        val places = NominatimResponseParser.parse(body, bias)

        assertEquals(1, places.size)
        val place = places.single()
        assertEquals("nominatim:42", place.id)
        assertEquals("Blue Bottle Coffee", place.name)
        assertEquals("1 Ferry Building, San Francisco, California", place.subtitle)
        assertEquals(PlaceType.FOOD, place.type)
        assertEquals(37.7955, place.coordinate.latitude, 0.0)
        assertEquals(-122.4019, place.coordinate.longitude, 0.0)
        assertNotNull(place.distanceMiles)
        assertTrue(place.distanceMiles!! > 1.0 && place.distanceMiles!! < 3.0)
    }

    @Test
    fun nominatimParser_fallsBackToFirstDisplayNamePartWhenNameIsMissing() {
        val body = """
            [
              {"place_id":7,"lat":"48.8584","lon":"2.2945","category":"tourism","type":"hotel",
               "display_name":"Hotel Example, 5 Rue de Test, Paris, France"}
            ]
        """.trimIndent()

        val places = NominatimResponseParser.parse(body, bias)

        val place = places.single()
        assertEquals("Hotel Example", place.name)
        assertEquals("5 Rue de Test, Paris, France", place.subtitle)
        assertEquals(PlaceType.LODGING, place.type)
    }

    @Test
    fun nominatimParser_readsExtraTagsPhoneWebsiteAndHours() {
        val body = """
            [
              {"place_id":42,"osm_type":"node","osm_id":123,"lat":"37.7955","lon":"-122.4019",
               "category":"amenity","type":"cafe","name":"Blue Bottle Coffee",
               "display_name":"Blue Bottle Coffee, 1 Ferry Building, San Francisco, California, 94111, United States",
               "extratags":{"phone":"+1 415-555-0100","website":"https://bluebottlecoffee.com","opening_hours":"Mo-Fr 07:00-18:00"}}
            ]
        """.trimIndent()

        val place = NominatimResponseParser.parse(body, bias).single()

        assertEquals("N123", place.osmRef)
        assertEquals("+1 415-555-0100", place.phone)
        assertEquals("https://bluebottlecoffee.com", place.website)
        assertEquals("7 AM – 6 PM", place.openingHours!!.days.first().hours)
        assertEquals("Closed", place.openingHours!!.days.last().hours)
        assertEquals("cafe", place.categoryLabel)
    }

    @Test
    fun nominatimParser_skipsItemsWithBadCoordinates() {
        val body = """
            [
              {"place_id":1,"lat":"not-a-number","lon":"2.2945","name":"Broken"},
              {"place_id":2,"lat":"95.0","lon":"2.2945","name":"Out of range"},
              {"place_id":3,"lat":"","lon":"","name":""}
            ]
        """.trimIndent()

        assertTrue(NominatimResponseParser.parse(body, bias).isEmpty())
    }

    @Test
    fun placeTypeFor_classifiesCommonOpenStreetMapTags() {
        assertEquals(PlaceType.FOOD, placeTypeFor("amenity", "restaurant"))
        assertEquals(PlaceType.FOOD, placeTypeFor("shop", "bakery"))
        assertEquals(PlaceType.SHOPPING, placeTypeFor("shop", "clothes"))
        assertEquals(PlaceType.LODGING, placeTypeFor("tourism", "hotel"))
        assertEquals(PlaceType.TRAVEL, placeTypeFor("amenity", "fuel"))
        assertEquals(PlaceType.TRAVEL, placeTypeFor("railway", "station"))
        assertEquals(PlaceType.PARK, placeTypeFor("leisure", "park"))
        assertEquals(PlaceType.PLACE, placeTypeFor("amenity", "bank"))
        assertEquals(PlaceType.PLACE, placeTypeFor("", ""))
    }
}
