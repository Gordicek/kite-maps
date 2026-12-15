package app.kite

import app.kite.core.LatLng
import app.kite.core.Place
import app.kite.core.TransitCall
import app.kite.core.TransitLeg
import app.kite.core.TransitTrip
import app.kite.core.TravelMode
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

/** What makes a saved transit trip itself: the run and the stops, never the times a delay moves. */
class TripIdentityTests {
    private val base = 1_800_000_000_000L
    private fun minutes(n: Long) = n * 60_000L

    private val stopA = "Olomouc,Envelopa"
    private val stopB = "Olomouc,hl.n."
    private val stopC = "Olomouc,Nová Ulice"

    private fun call(stopId: String, name: String, lat: Double, lng: Double, at: Long, timetable: Long? = null) =
        TransitCall(stopId, name, LatLng(lat, lng), arrival = at, departure = at, scheduledDeparture = timetable)

    /** One ride: boarded where [from] says and left where [to] says, by the run [runId]. */
    private fun ride(line: String, from: TransitCall, to: TransitCall, runId: String? = null, mode: String = "TRAM") =
        TransitLeg(isWalk = false, mode = mode, line = line, fromName = from.name, toName = to.name,
            depart = from.departure, arrive = to.arrival, calls = listOf(from, to),
            tripId = runId?.let { "transitous:$it" }, obehyTripId = runId?.let { "jdf:trip:$it" })

    private fun trip(vararg legs: TransitLeg) = TransitTrip(
        depart = legs.firstOrNull()?.depart, arrive = legs.lastOrNull()?.arrive,
        durationSeconds = 900.0, transfers = legs.count { !it.isWalk } - 1, legs = legs.toList(),
    )

    private fun walk(from: String, to: String, at: Long) = TransitLeg(isWalk = true, mode = "WALK", fromName = from, toName = to, depart = at, arrive = at + minutes(4))

    /** The 10:00 tram 1 from Envelopa to the main station. [delay] moves what is shown, never the timetable. */
    private fun tram(delay: Long = 0, run: String? = "1", board: String = stopA, provider: Int = 0, line: String = "1"): TransitTrip {
        val obehy = provider == 0
        fun stop(id: String, name: String, lat: Double, lng: Double, at: Long, timetable: Long) =
            call((if (obehy) "jdf:stop:" else "cz-CZPTT:") + id, name, lat, lng, at, timetable)
        val leg = ride(
            line,
            stop(board, board, 49.5930, 17.2620, base + delay, base),
            stop(stopB, stopB, 49.5910, 17.2700, base + minutes(9) + delay, base + minutes(9)),
            runId = run,
        )
        // Oběhy names a run by the timetable; Transitous only by its own id.
        return trip(if (obehy) leg else leg.copy(obehyTripId = null))
    }

    private val from = Place("home", "My street 1", LatLng(49.5925, 17.2610), "osm")
    private val to = Place("station", "Olomouc hl.n.", LatLng(49.5910, 17.2700), "osm")

    @Test fun aDelayDoesNotMakeASavedTripAStranger() {
        val saved = tram()
        assertTrue(sameTransitTrip(saved, tram(delay = minutes(7))), "the same run seven minutes late")
        assertTrue(sameTransitTrip(saved, tram(delay = -minutes(2))), "or a little early")
        assertTrue(sameTransitTrip(saved, tram()), "or exactly on time")
    }

    /** The same tram ten minutes later by the timetable: the next run. */
    private fun nextRun(delay: Long = 0): TransitTrip {
        val later = tram(run = "2", delay = delay).legs.single()
        fun shift(call: TransitCall) = call.copy(departure = call.departure!! + minutes(10), scheduledDeparture = call.scheduledDeparture!! + minutes(10))
        return trip(later.copy(
            scheduledDeparture = base + minutes(10),
            calls = later.calls.map(::shift),
            depart = later.depart!! + minutes(10), arrive = later.arrive!! + minutes(10),
        ))
    }

    @Test fun theNextRunOfTheSameLineIsAnotherTrip() {
        val saved = tram()
        assertFalse(sameTransitTrip(saved, nextRun()), "ten minutes later is another run")
        assertFalse(sameTransitTrip(saved, nextRun(delay = minutes(-9))), "even when that one is nine minutes late")
        assertFalse(sameTransitTrip(saved, tram(board = stopC)), "boarding somewhere else on the same run")
        assertFalse(sameTransitTrip(saved, tram(line = "2")), "another line")
    }

    @Test fun theSameRunFoundByTheOtherProviderIsStillTheSameTrip() {
        val savedByObehy = tram()
        val foundByTransitous = tram(delay = minutes(12), provider = 1)
        assertTrue(sameTransitTrip(savedByObehy, foundByTransitous), "other ids, other stop ids: the timetable and the stops tell")
    }

    @Test fun aTripWithAChangeIsItsRunsInTheirOrder() {
        val bus = { delay: Long, run: String -> ride("22", call("jdf:stop:$stopB", stopB, 49.5910, 17.2700, base + minutes(15) + delay, base + minutes(15)),
            call("jdf:stop:$stopC", stopC, 49.5800, 17.2500, base + minutes(28) + delay, base + minutes(28)), runId = run, mode = "BUS") }
        val saved = trip(tram().legs.single(), bus(0, "9"))
        assertTrue(sameTransitTrip(saved, trip(tram(delay = minutes(3)).legs.single(), bus(minutes(3), "9"))))
        assertFalse(sameTransitTrip(saved, trip(tram(delay = minutes(3)).legs.single(), bus(minutes(3), "10"))), "another bus")
        assertFalse(sameTransitTrip(saved, tram()), "the change is missing")
        // How the stop is reached on foot is not part of the connection; where it starts from is
        // what the saved entry compares (see the test on the planned places).
        assertTrue(sameTransitTrip(tram(), trip(walk(stopC, stopA, base), tram().legs.single())))
    }

    @Test fun aSavedEntryIsTheTripPlannedFromTheSamePlaces() {
        val plan = SavedPlan("Home → station", listOf(from, to), TravelMode.DRIVE, transit = true, offlineTrip = tram())
        assertTrue(plan.showsTrip(tram(delay = minutes(6)), listOf(from, to)))
        // The same street planned again: what the search knows about the place may have changed.
        assertTrue(plan.showsTrip(tram(), listOf(from.copy(rating = 4.5, address = "My street 1, Olomouc"), to)))
        // Planned from across town: another journey.
        assertFalse(plan.showsTrip(tram(), listOf(from.copy(location = LatLng(49.6000, 17.2610)), to)))
        assertFalse(plan.showsTrip(tram(), listOf(from)), "a journey with a stop in between")
        assertFalse(plan.copy(transit = false).showsTrip(tram(), listOf(from, to)), "a route by car is no transit trip")
    }

    @Test fun anOldEntryWithoutItsTripIsRecognisedByLinesAndDeparture() {
        val old = SavedPlan("Home → station", listOf(from, to), TravelMode.DRIVE, transit = true,
            transitDeparture = base, transitLines = tram().savedLineKeys())
        assertTrue(old.showsTrip(tram(delay = minutes(5)), listOf(from, to)), "a delay inside the old entry's margin")
        assertFalse(old.showsTrip(tram(delay = minutes(25)), listOf(from, to)), "too far off to be trusted")
        assertFalse(old.copy(transitLines = listOf("TRAM:4")).showsTrip(tram(), listOf(from, to)), "other lines")
    }

    @Test fun theIdentitySurvivesSavingAndLoading() {
        val plan = SavedPlan("Home → station", listOf(from, to), TravelMode.DRIVE, transit = true, offlineTrip = tram())
        val loaded = assertNotNull(SavedPlan.fromMap(plan.toMap()), "the entry as it comes back after a restart")
        val again = loaded.offlineTrip
        assertNotNull(again)
        assertTrue(sameTransitTrip(again!!, tram(delay = minutes(9))))
        assertTrue(loaded.showsTrip(tram(delay = minutes(9)), listOf(from, to)))
    }

    @Test fun savingTheSameRouteTwiceIsOneRoute() {
        val road = SavedPlan("To work", listOf(from, to), TravelMode.DRIVE)
        assertTrue(road.samePlanAs(road.copy(id = "another", name = "Another name")), "the name is not the route")
        assertFalse(road.samePlanAs(road.copy(mode = TravelMode.BIKE)))
        assertFalse(road.samePlanAs(road.copy(points = listOf(from.copy(location = LatLng(49.60, 17.26)), to))))
        assertFalse(road.samePlanAs(road.copy(transit = true, offlineTrip = tram())))
        val transit = SavedPlan("By tram", listOf(from, to), TravelMode.DRIVE, transit = true, offlineTrip = tram())
        assertTrue(transit.samePlanAs(transit.copy(id = "later", offlineTrip = tram(delay = minutes(4)))), "found again after a delay")
        assertFalse(transit.samePlanAs(transit.copy(id = "next", offlineTrip = tram(run = "2"))))
    }

    @Test fun aJourneyOnFootIsItsMinuteBetweenItsPlaces() {
        val stroll = trip(walk(stopA, stopB, base))
        assertTrue(sameTransitTrip(stroll, trip(walk(stopA, stopB, base))))
        assertFalse(sameTransitTrip(stroll, trip(walk(stopA, stopB, base + minutes(5)))))
        assertFalse(sameTransitTrip(stroll, trip(walk(stopC, stopB, base))))
        assertFalse(sameTransitTrip(stroll, tram()), "walking is not riding")
    }
}
