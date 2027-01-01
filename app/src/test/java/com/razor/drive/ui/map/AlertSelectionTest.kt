package com.razor.drive.ui.map

import com.razor.drive.R
import com.razor.drive.model.AlertFeed
import com.razor.drive.model.AppSettings
import com.razor.drive.model.GeoPoint
import com.razor.drive.model.RoadAlert
import com.razor.drive.model.RoadAlertCategory
import com.razor.drive.model.RoadAlertSubtype
import com.razor.drive.model.TrafficJam
import com.razor.drive.model.distanceMiles
import com.razor.drive.ui.search.formatMiles
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertSelectionTest {

    private val here = GeoPoint(48.8584, 2.2945)
    private val police = RoadAlert(
        id = "police-1",
        category = RoadAlertCategory.POLICE,
        location = GeoPoint(48.8580, 2.2940),
        roadName = "Avenue Anatole France",
        context = "Near Champ de Mars",
        description = "Speed trap",
        reporter = "wazer_1",
        reportedAtMillis = 1_700_000_000_000L,
        thumbsUpCount = 14,
    )
    private val crash = RoadAlert(
        id = "crash-1",
        category = RoadAlertCategory.CRASH,
        location = GeoPoint(48.8600, 2.3000),
    )
    private val jam = TrafficJam(
        id = "jam-1",
        level = 4,
        points = listOf(GeoPoint(48.8600, 2.3000), GeoPoint(48.8650, 2.3100)),
        street = "Quai Branly",
        reportedAtMillis = 1_699_999_700_000L,
    )
    private val feed = AlertFeed(alerts = listOf(police, crash), jams = listOf(jam))

    @Test
    fun alertTapFromProperties_readsIdAndCategory() {
        assertEquals(AlertTap("police-1", RoadAlertCategory.POLICE), alertTapFromProperties("police-1", "POLICE"))
        assertEquals(AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM), alertTapFromProperties("jam-1", "TRAFFIC_JAM"))
        assertEquals(AlertTap("custom-1", null), alertTapFromProperties("custom-1", null))
        assertNull(alertTapFromProperties(null, "POLICE"))
        assertNull(alertTapFromProperties("  ", "POLICE"))
        assertNull(alertTapFromProperties("police-1", "NOT_A_CATEGORY"))
    }

    @Test
    fun resolveIn_findsAlertByCategoryAndJamLine() {
        val resolved = AlertTap("police-1", RoadAlertCategory.POLICE).resolveIn(feed)!!
        assertEquals("police-1", resolved.id)
        assertEquals(RoadAlertCategory.POLICE, resolved.category)
        assertEquals(police.location, resolved.location)
        assertEquals("Avenue Anatole France", resolved.roadName)
        assertEquals("Near Champ de Mars", resolved.context)
        assertEquals("Speed trap", resolved.description)
        assertEquals("wazer_1", resolved.reporter)
        assertEquals(1_700_000_000_000L, resolved.reportedAtMillis)
        assertEquals(14, resolved.thumbsUpCount)
        assertNull(resolved.jamLevel)

        val resolvedJam = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
        assertEquals("jam-1", resolvedJam.id)
        assertEquals(RoadAlertCategory.TRAFFIC_JAM, resolvedJam.category)
        assertEquals("Quai Branly", resolvedJam.roadName)
        assertEquals(4, resolvedJam.jamLevel)
        assertEquals(jam.points, resolvedJam.jamPoints)
        assertEquals(jam.points.first(), resolvedJam.location)
        assertEquals(1_699_999_700_000L, resolvedJam.reportedAtMillis)
        assertEquals(0, resolvedJam.thumbsUpCount)
        assertEquals(0, AlertTap("crash-1", RoadAlertCategory.CRASH).resolveIn(feed)!!.thumbsUpCount)
    }

    @Test
    fun resolveIn_matchesCategoryAndIgnoresUnknownReports() {
        assertEquals("police-1", AlertTap("police-1", null).resolveIn(feed)?.id)
        assertEquals("jam-1", AlertTap("jam-1", null).resolveIn(feed)?.id)
        assertNull(AlertTap("police-1", RoadAlertCategory.CRASH).resolveIn(feed))
        assertNull(AlertTap("crash-1", RoadAlertCategory.POLICE).resolveIn(feed))
        assertNull(AlertTap("police-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed))
        assertNull(AlertTap("missing", RoadAlertCategory.POLICE).resolveIn(feed))
        assertNull(AlertTap("missing", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed))
    }

    @Test
    fun distanceMilesFrom_usesPinOrNearestJamPoint() {
        val pinDetails = AlertTap("police-1", RoadAlertCategory.POLICE).resolveIn(feed)!!
        assertEquals(distanceMiles(here, police.location), pinDetails.distanceMilesFrom(here), 1e-9)

        val jamDetails = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
        val firstPoint = distanceMiles(here, jam.points[0])
        val secondPoint = distanceMiles(here, jam.points[1])
        assertTrue(firstPoint < secondPoint)
        assertEquals(firstPoint, jamDetails.distanceMilesFrom(here), 1e-9)
    }

    @Test
    fun formatReportAge_showsJustNowMinutesHoursAndDays() {
        val now = 1_700_000_000_000L
        val hour = 60 * 60_000L
        val day = 24 * hour

        assertEquals("Just now", formatReportAge(now - 30_000L, now))
        assertEquals("Just now", formatReportAge(now + 5_000L, now))
        assertEquals("1 min ago", formatReportAge(now - 60_000L, now))
        assertEquals("10 min ago", formatReportAge(now - 10 * 60_000L, now))
        assertEquals("59 min ago", formatReportAge(now - 59 * 60_000L, now))
        assertEquals("1 h ago", formatReportAge(now - hour, now))
        assertEquals("2 h ago", formatReportAge(now - 125 * 60_000L, now))
        assertEquals("23 h ago", formatReportAge(now - 23 * hour - 59 * 60_000L, now))
        assertEquals("1 day ago", formatReportAge(now - day, now))
        assertEquals("1 day ago", formatReportAge(now - 47 * hour, now))
        assertEquals("2 days ago", formatReportAge(now - 2 * day, now))
        assertEquals("18 days ago", formatReportAge(now - 18 * day, now))
    }

    @Test
    fun formatReportAttribution_addsOptionalReporterToAge() {
        val now = 1_700_000_000_000L
        val reportedAt = now - 27 * 60_000L

        assertEquals("27 min ago by usa_yvpoibml", formatReportAttribution(reportedAt, "usa_yvpoibml", now))
        assertEquals(
            "18 days ago by no1uknow",
            formatReportAttribution(now - 18L * 24 * 60 * 60_000L, "no1uknow", now),
        )
        assertEquals("27 min ago", formatReportAttribution(reportedAt, null, now))
        assertEquals("27 min ago", formatReportAttribution(reportedAt, "   ", now))
        assertEquals("Reported by usa_yvpoibml", formatReportAttribution(null, " usa_yvpoibml ", now))
        assertNull(formatReportAttribution(null, null, now))
        assertNull(formatReportAttribution(null, "  ", now))
    }

    @Test
    fun descriptionLine_showsDescriptionOnlyWhenNotAlreadyInContextLine() {
        val base = AlertDetails(id = "c1", category = RoadAlertCategory.CLOSURE, location = here)

        assertEquals(
            "Bridge Closed for Replacement",
            base.copy(
                roadName = "W College Ave",
                context = "York",
                description = "Bridge Closed for Replacement",
            ).descriptionLine(),
        )
        assertNull(
            "a description already shown as context must not repeat",
            base.copy(roadName = "W College Ave", description = "Bridge Closed for Replacement").descriptionLine(),
        )
        assertNull(base.copy(description = "   ").descriptionLine())
        assertNull(base.descriptionLine())
    }

    @Test
    fun contextLine_joinsRoadAndContextAndFallsBackToDescription() {
        val base = AlertDetails(
            id = "a1",
            category = RoadAlertCategory.POLICE,
            location = police.location,
        )

        assertEquals(
            "SR-74 · Carlisle Ave Near West Manchester",
            base.copy(roadName = "SR-74", context = "Carlisle Ave Near West Manchester").contextLine(),
        )
        assertEquals(
            "Market Street · Speed trap",
            base.copy(roadName = "Market Street", description = "Speed trap").contextLine(),
        )
        assertEquals(
            "Market Street · Speed trap",
            base.copy(roadName = "Market Street", context = "Market Street", description = "Speed trap").contextLine(),
        )
        assertEquals("Market Street", base.copy(roadName = "Market Street", context = " ", description = "").contextLine())
        assertEquals("Near 2nd Street", base.copy(roadName = null, context = "Near 2nd Street").contextLine())
        assertNull(base.contextLine())
    }

    @Test
    fun notThereButton_showsOnlyOnRoadClosureCards() {
        val now = 1_700_000_000_000L
        RoadAlertCategory.entries.forEach { category ->
            val details = AlertDetails(id = "a-${category.name}", category = category, location = here)
            val state = details.toCardState(userLocation = here, nowMillis = now)
            assertEquals(
                "Not there visibility for $category",
                category == RoadAlertCategory.CLOSURE,
                details.showsNotThereButton(),
            )
            assertEquals(category == RoadAlertCategory.CLOSURE, state.showNotThere)
        }
        val stoppedCar = AlertDetails(
            id = "car-1",
            category = RoadAlertCategory.HAZARD,
            subtype = RoadAlertSubtype.CAR_STOPPED,
            location = here,
        )
        assertFalse("a car on the shoulder must not show Not there", stoppedCar.showsNotThereButton())
        assertFalse(stoppedCar.toCardState(here, now).showNotThere)
    }

    @Test
    fun toCardState_mapsClosureCardFieldsFromTheAlertModel() {
        val now = 1_700_000_000_000L
        val near = GeoPoint(48.8580, 2.2940)
        val closure = AlertDetails(
            id = "closure-1",
            category = RoadAlertCategory.CLOSURE,
            location = near,
            roadName = "W College Ave",
            context = "York",
            description = "Bridge Closed for Replacement",
            reporter = "no1uknow",
            reportedAtMillis = now - 18L * 24 * 60 * 60_000L,
            thumbsUpCount = 7,
        )

        val state = closure.toCardState(userLocation = here, nowMillis = now, thumbsUpActive = true)

        assertEquals("closure-1", state.alertId)
        assertEquals(RoadAlertCategory.CLOSURE, state.category)
        assertEquals(R.string.alert_title_closure, state.titleRes)
        assertEquals(R.drawable.ic_road_closed, state.iconRes)
        assertEquals(alertPinColor(RoadAlertCategory.CLOSURE), state.badgeColor)
        assertEquals(formatMiles(distanceMiles(here, near)), state.distanceText)
        assertEquals("W College Ave · York", state.locationLine)
        assertEquals("Bridge Closed for Replacement", state.detailText)
        assertEquals("18 days ago by no1uknow", state.attributionText)
        assertEquals(7, state.thumbsUpCount)
        assertTrue(state.thumbsUpActive)
        assertTrue(state.showNotThere)
    }

    @Test
    fun toCardState_mapsOtherAlertTypesWithoutNotThere() {
        val now = 1_700_000_000_000L
        val policeState = AlertDetails(
            id = "police-1",
            category = RoadAlertCategory.POLICE,
            location = police.location,
            roadName = police.roadName,
            context = police.context,
            description = police.description,
            reporter = police.reporter,
            reportedAtMillis = police.reportedAtMillis,
            thumbsUpCount = police.thumbsUpCount,
        ).toCardState(userLocation = here, nowMillis = now)
        assertEquals(R.string.alert_title_police, policeState.titleRes)
        assertEquals(R.drawable.ic_police, policeState.iconRes)
        assertEquals(alertPinColor(RoadAlertCategory.POLICE), policeState.badgeColor)
        assertEquals("Avenue Anatole France · Near Champ de Mars", policeState.locationLine)
        assertEquals("Speed trap", policeState.detailText)
        assertFalse(policeState.showNotThere)

        val jamState = AlertTap("jam-1", RoadAlertCategory.TRAFFIC_JAM).resolveIn(feed)!!
            .toCardState(userLocation = here, nowMillis = now)
        assertEquals(R.string.alert_title_traffic_jam, jamState.titleRes)
        assertEquals(R.drawable.ic_traffic_jam, jamState.iconRes)
        assertEquals(jamColorArgb(4), jamState.badgeColor)
        assertEquals("Quai Branly", jamState.locationLine)
        assertFalse(jamState.showNotThere)

        val carState = AlertDetails(
            id = "car-1",
            category = RoadAlertCategory.HAZARD,
            subtype = RoadAlertSubtype.CAR_STOPPED,
            location = here,
        ).toCardState(userLocation = null, nowMillis = now)
        assertEquals(R.string.alert_title_car_stopped, carState.titleRes)
        assertEquals(R.drawable.ic_car_shoulder, carState.iconRes)
        assertNull(carState.distanceText)
        assertFalse(carState.showNotThere)
    }

    @Test
    fun mobilePoliceCamera_usesMobileLabelSpeedCameraIconAndPoliceSwitch() {
        val mobile = AlertDetails(
            id = "mobile-1",
            category = RoadAlertCategory.SPEED_CAMERA,
            subtype = RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
            location = here,
            roadName = "Winands Rd",
            context = "Owings Mills",
            reporter = "anonymous",
            reportedAtMillis = 1_700_000_000_000L,
            thumbsUpCount = 10,
        )
        val state = mobile.toCardState(userLocation = here, nowMillis = 1_700_000_100_000L)

        assertEquals(R.string.alert_title_mobile_police_camera, alertDetailsTitleRes(mobile))
        assertEquals(R.string.alert_title_mobile_police_camera, state.titleRes)
        assertEquals(R.drawable.ic_speed_camera, state.iconRes)
        assertEquals(
            R.drawable.ic_speed_camera,
            alertPinIconRes(RoadAlertCategory.SPEED_CAMERA, RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA),
        )
        assertEquals(
            RoadAlertCategory.SPEED_CAMERA,
            alertCategoryForSubtype(RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA),
        )
        assertNotEquals(
            "the mobile camera pin needs its own registered icon bitmap",
            alertIconId(RoadAlertCategory.SPEED_CAMERA),
            alertIconId(RoadAlertCategory.SPEED_CAMERA, RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA),
        )
        assertEquals("Winands Rd · Owings Mills", state.locationLine)
        assertEquals(10, state.thumbsUpCount)
        assertFalse("mobile police camera cards must not show Not there", state.showNotThere)

        val report = RoadAlert(
            id = "mobile-1",
            category = RoadAlertCategory.SPEED_CAMERA,
            location = here,
            subtype = RoadAlertSubtype.POLICE_WITH_MOBILE_CAMERA,
        )
        assertFalse(
            "the Police and speed traps switch must hide mobile police cameras",
            AppSettings(alertPolice = false).isAlertVisible(report),
        )
        assertTrue(AppSettings(alertPolice = true).isAlertVisible(report))
    }

    @Test
    fun alertCategoryTitleRes_hasATitleForEveryCategory() {
        val titles = RoadAlertCategory.entries.map(::alertCategoryTitleRes)
        assertEquals(RoadAlertCategory.entries.size, titles.toSet().size)
    }

    @Test
    fun alertPinIconRes_mapsClosureAndTrafficJamToTheirOwnIcons() {
        assertEquals(R.drawable.ic_road_closed, alertPinIconRes(RoadAlertCategory.CLOSURE))
        assertEquals(R.drawable.ic_traffic_jam, alertPinIconRes(RoadAlertCategory.TRAFFIC_JAM))
        assertNotEquals(
            "a road closure must not fall back to the hazard icon",
            R.drawable.ic_hazard,
            alertPinIconRes(RoadAlertCategory.CLOSURE),
        )
        assertNotEquals(
            "a road closure must not reuse the construction cone",
            alertPinIconRes(RoadAlertCategory.ROADWORKS),
            alertPinIconRes(RoadAlertCategory.CLOSURE),
        )
    }

    @Test
    fun alertPinIconRes_hasADistinctIconForEveryCategory() {
        val icons = RoadAlertCategory.entries.map(::alertPinIconRes)
        assertEquals(RoadAlertCategory.entries.size, icons.toSet().size)
    }

    @Test
    fun stoppedCarHazard_usesCarIconAndTitleWhileGenericHazardsKeepTheTriangle() {
        val car = RoadAlert(
            id = "car-1",
            category = RoadAlertCategory.HAZARD,
            subtype = RoadAlertSubtype.CAR_STOPPED,
            location = here,
            roadName = "US-30 E",
        )
        val details = AlertTap("car-1", RoadAlertCategory.HAZARD)
            .resolveIn(AlertFeed(alerts = listOf(car)))!!

        assertEquals(RoadAlertSubtype.CAR_STOPPED, details.subtype)
        assertEquals(R.string.alert_title_car_stopped, alertDetailsTitleRes(details))
        assertEquals(R.drawable.ic_car_shoulder, alertPinIconRes(details.category, details.subtype))
        assertEquals(R.drawable.ic_car_shoulder, alertPinIconRes(RoadAlertCategory.HAZARD, RoadAlertSubtype.CAR_STOPPED))
        assertNotEquals(
            "a stopped-car hazard must not use the generic hazard triangle",
            R.drawable.ic_hazard,
            alertPinIconRes(RoadAlertCategory.HAZARD, RoadAlertSubtype.CAR_STOPPED),
        )
        assertNotEquals(
            "the stopped-car marker needs its own registered icon bitmap",
            alertIconId(RoadAlertCategory.HAZARD),
            alertIconId(RoadAlertCategory.HAZARD, RoadAlertSubtype.CAR_STOPPED),
        )

        val generic = details.copy(subtype = RoadAlertSubtype.NONE)
        assertEquals(R.string.alert_title_hazard, alertDetailsTitleRes(generic))
        assertEquals(R.drawable.ic_hazard, alertPinIconRes(generic.category, generic.subtype))
        assertEquals(R.drawable.ic_hazard, alertPinIconRes(RoadAlertCategory.HAZARD))
    }

    @Test
    fun stoppedCarHazard_respectsTheHazardsToggle() {
        val category = alertCategoryForSubtype(RoadAlertSubtype.CAR_STOPPED)

        assertEquals(RoadAlertCategory.HAZARD, category)
        assertFalse("the Hazards switch must hide stopped-car reports", AppSettings(alertHazards = false).isAlertCategoryVisible(category!!))
        assertTrue("the Hazards switch must show stopped-car reports when on", AppSettings(alertHazards = true).isAlertCategoryVisible(category))
    }

    @Test
    fun stoppedCarHazard_hasItsOwnToggleSeparateFromGeneralHazards() {
        val stoppedCar = RoadAlert(
            id = "car-1",
            category = RoadAlertCategory.HAZARD,
            subtype = RoadAlertSubtype.CAR_STOPPED,
            location = here,
        )
        val genericHazard = RoadAlert(
            id = "hazard-1",
            category = RoadAlertCategory.HAZARD,
            location = here,
        )

        val stoppedOff = AppSettings(alertStoppedCars = false)
        assertFalse("the Stopped cars switch hides stopped-car reports", stoppedOff.isAlertVisible(stoppedCar))
        assertTrue("the Stopped cars switch leaves general hazards on", stoppedOff.isAlertVisible(genericHazard))
        assertTrue(AppSettings(alertStoppedCars = true).isAlertVisible(stoppedCar))
    }

    @Test
    fun markerAlertCategories_keepClosureAsPinAndTrafficJamAsLines() {
        assertTrue(RoadAlertCategory.CLOSURE in markerAlertCategories)
        assertTrue(RoadAlertCategory.TRAFFIC_JAM !in markerAlertCategories)
    }

    @Test
    fun jamColors_matchHexAndArgb() {
        assertEquals("#991B1B", jamColorHex(5))
        assertEquals("#DC2626", jamColorHex(4))
        assertEquals("#EF4444", jamColorHex(3))
        assertEquals("#F97316", jamColorHex(2))
        assertEquals("#F59E0B", jamColorHex(0))
        assertEquals(0xFFEF4444.toInt(), jamColorArgb(3))
    }
}
