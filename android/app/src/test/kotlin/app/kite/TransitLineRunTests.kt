package app.kite

import app.kite.core.Json
import app.kite.core.LatLng
import app.kite.core.ObehyVehicle
import app.kite.core.TransitRealtimeKind
import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/**
 * The course the page of a line shows, read from the real shape of Oběhy.cz's timetable (a day
 * of Olomouc's tram 3): some services start part of the way, the full row is 16 stops, the short
 * turns are parts of it.
 */
class TransitLineRunTests {
    private fun json(name: String): Map<String, Any?> {
        @Suppress("UNCHECKED_CAST")
        return Json.obj(javaClass.getResourceAsStream("/transit/$name")!!.readBytes()) as Map<String, Any?>
    }

    private val timetable = json("obehey-line3-timetable.json")
    private val info = assertNotNull(TransitDetailParser.line(json("obehey-line3.json"), czech = false))
    /** The full row towards U kapličky, 16 stops from Fibichova. */
    private val toKaplicky = info.patterns[0]
    /** The full row the other way. */
    private val toFibichova = info.patterns[3]

    private fun at(clock: String) = assertNotNull(app.kite.core.Transitous.date("2026-12-14T$clock+01:00"))
    // The sample timetable is in Olomouc. Do not depend on the CI host zone or locale spacing.
    private val clock = java.time.format.DateTimeFormatter.ofPattern("h:mm a", java.util.Locale.US)
        .withZone(java.time.ZoneId.of("Europe/Prague"))
    private fun hhmm(epoch: Long?) = epoch?.let { clock.format(java.time.Instant.ofEpochMilli(it)) }

    private fun vehicle(trip: String, delay: Int?, source: String = "idsok") = ObehyVehicle(
        id = "vehicle-1", position = LatLng(49.5910, 17.2700), bearing = 0.0, reportedAt = 1L,
        line = "3", mode = "tram", tripId = trip, serviceDate = "2026-12-14", headsign = toKaplicky.headsign,
        delay = delay, source = source,
    )

    @Test fun withoutAVehicleTheNextServiceOfTheDayIsShownWithItsTimes() {
        val now = at("04:40:00")
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, emptyList(), now, agency = info.agency))
        assertEquals("jdf:trip:895003:261213:12", run.tripId, "the one that leaves Fibichova at 4:57")
        assertEquals(16, run.stops.size)
        assertEquals("Olomouc,Fibichova", run.stops.first().place.name)
        assertEquals("Olomouc,U kapličky", run.stops.last().place.name)
        assertEquals("4:57 AM", hhmm(run.stops[0].departure))
        assertEquals("4:58 AM", hhmm(run.stops[1].departure))
        assertEquals("5:19 AM", hhmm(run.stops.last().arrival))
        assertEquals(60_000L, run.stops[1].departure!! - run.stops[0].departure!!, "one minute to the station")
        assertEquals(TransitRealtimeKind.SCHEDULED, run.realtime)
        assertNull(run.delayMinutes)
        assertTrue(run.stops.none { it.passed }, "nothing of a service still to come has been passed")
        assertEquals(0, run.currentIndex(now), "a service still to come starts at its first stop")
        assertEquals("Olomouc,U kapličky", run.headsign)
        assertEquals("3", run.line.line)
        assertEquals("Dopravní podnik města Olomouce, a.s.", run.agency)
    }

    @Test fun aRunningVehicleBringsItsDelayAndSaysWhereItIs() {
        val now = at("05:00:00")
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, listOf(vehicle("jdf:trip:895003:261213:12", delay = 4)), now))
        assertEquals("jdf:trip:895003:261213:12", run.tripId)
        assertEquals(TransitRealtimeKind.LIVE_GPS, run.realtime)
        assertEquals("gps", run.positionSource)
        assertEquals(4, run.delayMinutes)
        assertEquals("vehicle-1", run.vehicleId)
        // 4:57, 4:58 and 4:59 are behind it at 5:00; it is on its way to Žižkovo nám., due 5:01.
        assertEquals(listOf(true, true, true, false), run.stops.take(4).map { it.passed })
        assertEquals(3, run.currentIndex(now), "the stop the vehicle is heading for")
        assertEquals("Olomouc,Žižkovo nám.", run.stops[run.currentIndex].place.name)
        // The stops still ahead move by the delay, and say what the timetable had for them.
        assertEquals("5:05 AM", hhmm(run.stops[3].departure))
        assertEquals("5:01 AM", hhmm(run.stops[3].scheduledDeparture))
        assertEquals("5:23 AM", hhmm(run.stops.last().arrival))
        // The stops behind it keep the times they were due.
        assertEquals("4:57 AM", hhmm(run.stops[0].departure))
        assertEquals(run.stops[0].scheduledDeparture, run.stops[0].departure)
    }

    @Test fun aVehicleKnownOnlyFromItsDelayIsNotPassedOffAsAGpsPosition() {
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, listOf(
            vehicle("jdf:trip:895003:261213:12", delay = -2, source = "transitous-14")), at("05:00:00")))
        assertEquals(TransitRealtimeKind.ESTIMATED, run.realtime)
        assertEquals("estimate-delay", run.positionSource)
        assertEquals(-2, run.delayMinutes)
        assertEquals("4:59 AM", hhmm(run.stops[3].departure), "two minutes early")
    }

    @Test fun aVehicleOnTheWayOutranksTheTimetableEvenWhenItsServiceSkipsTheFirstStop() {
        val now = at("04:20:00")
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, listOf(vehicle("jdf:trip:895003:261213:2", delay = 1)), now))
        assertEquals("jdf:trip:895003:261213:2", run.tripId, "the vehicle's own service")
        assertNull(run.stops[0].departure, "it never calls at Fibichova, so there is no time to show")
        assertTrue(run.stops[0].passed, "a stop it does not call at counts as behind it")
        assertEquals("4:14 AM", hhmm(run.stops[1].departure), "hl.nádr. at 4:14: already behind the vehicle, so the time it was due")
        assertEquals("4:22 AM", hhmm(run.stops[6].departure), "U Sv. Mořice at 4:21 by the timetable")
        // At 4:20 it has left Nám.Republiky (4:19) and is on its way to U Sv. Mořice (4:21).
        assertEquals("Olomouc,U Sv. Mořice", run.stops[run.currentIndex(now)].place.name)
        assertEquals(listOf(true, true, true, true, true, true, false), run.stops.take(7).map { it.passed })
    }

    @Test fun aServiceThatStartsPartWayIsNotTheNextOneFromTheFirstStop() {
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, emptyList(), at("04:10:00")))
        assertEquals("jdf:trip:895003:261213:12", run.tripId, "4:14 from the station does not count for Fibichova: 4:57 is next")
    }

    @Test fun afterTheLastServiceTheLastOneIsShownAndTheOtherDirectionIsReadToo() {
        val late = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, emptyList(), at("23:50:00")))
        assertEquals("jdf:trip:895003:261213:14", late.tripId, "the last one to have left Fibichova")
        assertTrue(late.stops.all { it.passed })
        assertEquals(15, late.currentIndex(at("23:50:00")), "nothing left to head for but the end")
        val back = assertNotNull(TransitDetailParser.run(timetable, toFibichova, 3, emptyList(), at("04:40:00")))
        assertEquals("jdf:trip:895003:261213:1", back.tripId, "towards Fibichova the 4:36 is on its way at 4:40")
        assertEquals("Olomouc,U kapličky", back.stops.first().place.name)
        assertEquals("Olomouc,Fibichova", back.stops.last().place.name)
        assertEquals("4:36 AM", hhmm(back.stops[0].departure))
        assertEquals("4:58 AM", hhmm(back.stops.last().arrival))
        assertEquals("Olomouc,V Kotlině", back.stops[back.currentIndex(at("04:40:00"))].place.name, "due at 4:41, the stop it is heading for at 4:40")
    }

    @Test fun aServiceStillRunningIsPreferredToTheNextOne() {
        // 5:10: the 4:57 is on its way to Okresní soud, the 5:09 has just left too; the one that left most recently is shown.
        val run = assertNotNull(TransitDetailParser.run(timetable, toKaplicky, 0, emptyList(), at("05:10:00")))
        assertEquals("jdf:trip:895003:261213:14", run.tripId)
        assertEquals("5:09 AM", hhmm(run.stops[0].departure))
        assertEquals("Olomouc,hl.nádr.", run.stops[run.currentIndex(at("05:10:00"))].place.name, "due at 5:10, not passed at 5:10:00")
    }

    @Test fun aShortTurnIsReadInsideTheFullRow() {
        val fromHeroesSquare = info.patterns[1]
        assertEquals(9, fromHeroesSquare.stops.size)
        assertEquals("Olomouc,Nám.Hrdinů", fromHeroesSquare.stops.first().name)
        val run = assertNotNull(TransitDetailParser.run(timetable, fromHeroesSquare, 1, emptyList(), at("05:00:00")))
        // At 5:00 the 4:44 from the station is between V Kotlině (4:59) and Trnkova (5:01).
        assertEquals("jdf:trip:895003:261213:8", run.tripId)
        assertEquals(9, run.stops.size)
        assertEquals("4:53 AM", hhmm(run.stops[0].departure), "Nám.Hrdinů is the eighth stop of the full row")
        assertEquals("4:54 AM", hhmm(run.stops[1].departure), "Okresní soud follows")
        assertEquals("5:05 AM", hhmm(run.stops.last().arrival))
        assertEquals("Olomouc,Trnkova", run.stops[run.currentIndex(at("05:00:00"))].place.name)
        assertEquals(listOf(true, true, true, true, true, false), run.stops.take(6).map { it.passed })
        assertEquals(fromHeroesSquare.paths, run.paths, "the track is that of the pattern")
    }

    @Test fun aLineWhoseStopsAreNotInTheTimetableHasNoCourseToShow() {
        val elsewhere = toKaplicky.copy(stops = toKaplicky.stops.drop(1) + toKaplicky.stops.first())
        assertNull(TransitDetailParser.run(timetable, elsewhere, 0, emptyList(), at("04:40:00")), "the order of the stops is the order of the row")
        // A direction is found by its number first; a pattern without one is placed by its position.
        assertNull(TransitDetailParser.run(timetable, toKaplicky.copy(direction = null), 9, emptyList(), at("04:40:00")), "no such direction")
        assertNotNull(TransitDetailParser.run(timetable, toKaplicky.copy(direction = null), 0, emptyList(), at("04:40:00")), "its place in the list")
        assertFalse(toKaplicky.stops.isEmpty())
    }
}
