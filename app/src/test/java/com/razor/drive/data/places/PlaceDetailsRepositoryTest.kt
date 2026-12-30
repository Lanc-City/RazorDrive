package com.razor.drive.data.places

import com.razor.drive.data.network.JsonHttpClient
import com.razor.drive.model.OpeningHoursDay
import com.razor.drive.testPlace
import java.time.LocalDateTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlaceDetailsRepositoryTest {

    @Test
    fun parseHours_readsWeekRangesAndOpenNow() {
        val mondayMorning = LocalDateTime.of(2026, 6, 15, 10, 0)
        val hours = parseOsmOpeningHours("Mo-Fr 09:00-17:00; Sa 10:00-14:00; Su off", mondayMorning)!!

        assertEquals(7, hours.days.size)
        assertEquals(OpeningHoursDay("Monday", "9 AM – 5 PM"), hours.days[0])
        assertEquals(OpeningHoursDay("Friday", "9 AM – 5 PM"), hours.days[4])
        assertEquals(OpeningHoursDay("Saturday", "10 AM – 2 PM"), hours.days[5])
        assertEquals(OpeningHoursDay("Sunday", "Closed"), hours.days[6])
        assertEquals(true, hours.openNow)

        val mondayEvening = LocalDateTime.of(2026, 6, 15, 18, 0)
        assertEquals(false, parseOsmOpeningHours("Mo-Fr 09:00-17:00", mondayEvening)!!.openNow)
    }

    @Test
    fun parseHours_reads24AndSevenAndMultipleRanges() {
        val always = parseOsmOpeningHours("24/7", LocalDateTime.of(2026, 6, 15, 3, 0))!!
        assertEquals(true, always.openNow)
        assertTrue(always.days.all { it.hours == "Open 24 hours" })

        val split = parseOsmOpeningHours("Mo 07:00-12:00,13:00-18:00", LocalDateTime.of(2026, 6, 15, 12, 30))!!
        assertEquals("7 AM – 12 PM, 1 PM – 6 PM", split.days[0].hours)
        assertEquals(false, split.openNow)
        assertEquals(true, parseOsmOpeningHours("Mo 07:00-12:00,13:00-18:00", LocalDateTime.of(2026, 6, 15, 13, 0))!!.openNow)
    }

    @Test
    fun parseHours_skipsUnusableText() {
        assertNull(parseOsmOpeningHours(""))
        assertNull(parseOsmOpeningHours("by appointment"))
        assertNull(parseOsmOpeningHours("PH off"))
    }

    @Test
    fun enrich_fillsPhoneWebsiteAndHoursFromNominatimLookup() = runTest {
        var requested: Request? = null
        val body = """
            [{"osm_id":"123","osm_type":"node",
              "address":{"house_number":"24","road":"Main Street","city":"York","state":"Pennsylvania","postcode":"17401"},
              "extratags":{"phone":"+1 717-555-0100","website":"https://example.com","opening_hours":"Mo-Fr 08:00-18:00"}}]
        """.trimIndent()
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            requested = chain.request()
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(body.toResponseBody("application/json".toMediaType()))
                .build()
        }.build()
        val repository = OsmPlaceDetailsRepository(
            http = JsonHttpClient(client, StandardTestDispatcher(testScheduler)),
            now = { LocalDateTime.of(2026, 6, 15, 9, 0) },
        )
        val place = testPlace().copy(osmRef = "N123", fullAddress = "", phone = "", website = "", openingHours = null)

        assertTrue(repository.needsDetails(place))
        val enriched = repository.enrich(place)

        val url = requested!!.url
        assertEquals("/lookup", url.encodedPath)
        assertEquals("N123", url.queryParameter("osm_ids"))
        assertEquals("1", url.queryParameter("extratags"))
        assertEquals("+1 717-555-0100", enriched.phone)
        assertEquals("https://example.com", enriched.website)
        assertEquals("24 Main Street, York, Pennsylvania, 17401", enriched.fullAddress)
        assertNotNull(enriched.openingHours)
        assertEquals(true, enriched.openingHours!!.openNow)

        // A Google place without an OSM reference or a complete OSM place needs no lookup.
        assertFalse(repository.needsDetails(testPlace()))
        assertFalse(repository.needsDetails(enriched))
    }

    @Test
    fun enrich_networkFailureKeepsBasicPlace() = runTest {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(503)
                .message("Unavailable")
                .body("".toResponseBody(null))
                .build()
        }.build()
        val repository = OsmPlaceDetailsRepository(
            http = JsonHttpClient(client, StandardTestDispatcher(testScheduler)),
        )
        val place = testPlace().copy(osmRef = "N123", phone = "")

        assertEquals(place, repository.enrich(place))
    }
}
