package app.kite

import app.kite.core.LatLng
import app.kite.core.ObehyVehicle
import app.kite.core.TransitLeg
import app.kite.core.TransitRealtimeKind
import app.kite.ui.StopStage
import app.kite.ui.departureCountdown
import app.kite.ui.stopCardSize
import app.kite.ui.stopStage
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TransitDetailModelTests {
    private fun json(name: String): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return app.kite.core.Json.obj(javaClass.getResourceAsStream("/transit/$name")!!.readBytes()) as Map<String, Any?>
    }

    @Test fun aLineHasItsDirectionsWithTheirStopsAndTrack() {
        val line = assertNotNull(TransitDetailParser.line(json("obehey-line1.json"), czech = true))
        assertEquals("1", line.label)
        assertEquals("Dopravní podnik města Olomouce, a.s.", line.agency)
        assertEquals(2, line.patterns.size)
        assertEquals(listOf(0, 1), line.patterns.map { it.direction }, "directions are shown by their number, not by the order the feed sends them")
        val toNovaUlice = line.patterns[0]
        assertEquals("Olomouc,Nová Ulice", toNovaUlice.headsign)
        assertEquals(11, toNovaUlice.stops.size, "the eleven stops of the line page")
        assertEquals("Olomouc,Fibichova", toNovaUlice.stops.first().name)
        val toFibichova = line.patterns[1]
        assertEquals("Olomouc,Nová Ulice", toFibichova.stops.first().name)
        assertEquals(1, toFibichova.paths.size, "the track between the stops is real geometry")
        assertTrue(toFibichova.paths[0].size >= 10)
        assertEquals(0x7A0200, line.line.color)
        assertTrue(line.features.isNotEmpty())
        assertNull(TransitDetailParser.line(emptyMap(), czech = false))
    }

    @Test fun aRunningVehicleShowsPassedStopsBehindAndTheNextOneAhead() {
        val vehicle = ObehyVehicle(
            id = "idsok:trip:S-895001-161", position = LatLng(49.5927, 17.2767), bearing = 46.0, reportedAt = 1_800_000_000_000L,
            line = "1", mode = "tram", tripId = "jdf:trip:895001:261213:161", serviceDate = "2026-12-14", headsign = "Olomouc,Fibichova",
            delay = 2, source = "idsok",
        )
        val run = assertNotNull(TransitDetailParser.trip(json("obehey-trip-live.json"), vehicle, now = app.kite.core.Transitous.date("2026-12-14T18:54:30+01:00")!!))
        assertEquals(11, run.stops.size)
        assertEquals(9, run.currentIndex, "hl.n. is the stop the tram is heading for; Fibichova comes after it")
        assertEquals(StopStage.PASSED, stopStage(7, run, 1L))
        assertEquals(StopStage.CURRENT, stopStage(9, run, 1L))
        assertEquals(StopStage.NEXT, stopStage(10, run, 1L))
        assertTrue(run.isPassed(8, 1L))
        assertFalse(run.isPassed(9, 1L))
        assertEquals("gps", run.positionSource, "a position the vehicle reported is never shown as an estimate")
        assertEquals(2, run.delayMinutes)
        assertEquals(TransitRealtimeKind.ESTIMATED, run.realtime)
        assertEquals("Olomouc,Envelopa", run.stops[7].place.name)
        assertTrue(run.stops[7].departure!! > run.stops[7].scheduledDeparture!!, "the real time is after the planned one")
        assertEquals("idsok:trip:S-895001-161", run.vehicleId)
        assertEquals(1, run.paths.size)
        assertEquals("Olomouc,Fibichova", run.headsign)
    }

    @Test fun aTimetableVehicleIsMarkedAsAnEstimate() {
        val vehicle = ObehyVehicle("x", null, null, 0L, "1", "tram", "jdf:trip:895001:261213:161", "2026-12-14", null, null, "transitous-tt")
        val run = TransitDetailParser.trip(json("obehey-trip-live.json"), vehicle, now = 1L)!!
        assertEquals("estimate-timetable", run.positionSource)
        assertNull(TransitDetailParser.trip(emptyMap(), vehicle, now = 1L), "no calls, no course")
    }

    @Test fun aTransitousLegBecomesTheSameCourse() {
        val at = app.kite.core.Transitous.date("2026-12-14T17:55:00Z")!!
        val call = app.kite.core.TransitCall("s1", "Envelopa", LatLng(49.59, 17.26), at, at + 30_000, platform = "3")
        val leg = TransitLeg(false, "TRAM", "4", 0x7A0200, fromName = "A", toName = "B", depart = at, arrive = at + 90_000,
            path = listOf(LatLng(49.59, 17.26), LatLng(49.591, 17.262)), calls = listOf(call, call.copy(stopId = "s2", name = "Flora")), tripId = "t")
        val run = TransitDetailParser.trip(leg, live = null, vehicleId = "v", positionSource = null)
        assertEquals("4", run.line.line)
        assertEquals(2, run.stops.size)
        assertEquals("estimate-timetable", run.positionSource)
        assertEquals(TransitRealtimeKind.SCHEDULED, run.realtime)
        assertEquals("3", run.stops[0].platform)
        assertEquals(1, run.paths.size)
    }

    @Test fun theLinePageShowsMinutesAfterTheFirstStopAndTheNextDeparturesAtAStop() {
        val timetable = json("obehey-line1-timetable.json")
        val noon = app.kite.core.Transitous.date("2026-12-14T12:00:00+01:00")!!
        val offsets = TransitDetailParser.offsets(timetable, 1, 0, noon)
        assertEquals(11, offsets.size)
        assertEquals(0, offsets[0])
        assertTrue(offsets.zipWithNext().all { (a, b) -> b > a }, "stops come later and later")
        assertEquals(listOf(0, 2, 3, 4, 5, 7, 9, 11, 12, 14, 15), offsets, "minutes after the first stop for the service chosen at that hour")
        assertTrue(TransitDetailParser.offsets(timetable, 9, 9, noon).isEmpty())
        assertEquals(listOf(0, 2, 3, 4, 5, 7, 9, 11, 12, 14, 15), TransitDetailParser.offsets(timetable, null, 1, noon), "without a direction number the place in the list decides")
        val next = TransitDetailParser.nextAtStop(timetable, 1, 0, 7, app.kite.core.Transitous.date("2026-12-14T04:49:00+01:00")!!, count = 3)
        assertEquals(3, next.size)
        assertTrue(next.all { it >= app.kite.core.Transitous.date("2026-12-14T04:48:00+01:00")!! })
        assertTrue(TransitDetailParser.nextAtStop(timetable, 0, 0, 10, app.kite.core.Transitous.date("2026-12-14T21:00:00+01:00")!!).isEmpty(), "nothing leaves after the last service")
    }

    @Test fun theStopCardHasThreeSizesAndBackReturnsToTheMap() {
        assertEquals(app.kite.ui.StopCardSize.MINI, stopCardSize(app.kite.SheetDetent.PEEK, coversAnotherCard = false))
        assertEquals(app.kite.ui.StopCardSize.MEDIUM, stopCardSize(app.kite.SheetDetent.HALF, coversAnotherCard = false))
        assertEquals(app.kite.ui.StopCardSize.EXPANDED, stopCardSize(app.kite.SheetDetent.FULL, coversAnotherCard = false))
        assertEquals(app.kite.ui.StopCardSize.MEDIUM, stopCardSize(app.kite.SheetDetent.PEEK, coversAnotherCard = true), "over a route card the stop never shrinks to a strip")
        val now = 1_000_000L
        assertTrue(departureCountdown(now - 5_000, now).isNow)
        assertEquals(1, departureCountdown(now + 60_000, now).minutes)
        assertEquals(59, departureCountdown(now + 59 * 60_000, now).minutes)
        assertTrue(departureCountdown(now + 60 * 60_000, now).isClock)
        assertTrue(departureCountdown(now + 125_000, now).let { it.minutes == 3 && !it.isNow && !it.isClock }, "the figure rounds up: 2:05 left reads as 3 min")
    }
}
