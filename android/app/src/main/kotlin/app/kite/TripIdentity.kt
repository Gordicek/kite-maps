package app.kite

import app.kite.core.Place
import app.kite.core.TransitCall
import app.kite.core.TransitLeg
import app.kite.core.TransitTrip
import kotlin.math.abs

/**
 * What makes a transit trip itself.
 *
 * Not its times: a delay moves them, so a trip saved at 10:00 would be a stranger at 10:07.
 * A trip is the runs it rides and where each is boarded and left. A run is the id the provider
 * gives it where there is one, and otherwise the timetable minute it leaves at; two runs of one
 * line never leave the same stop within [SAME_RUN_MILLIS] of each other.
 */
private const val SAME_RUN_MILLIS = 60_000L

/** How far apart the two ends of a plan may be planned from and still be the same journey. */
private const val SAME_PLACE_METERS = 250.0

/** The same stop of the same provider, or the same name at the same spot when the providers differ. */
private fun sameStop(a: TransitCall?, b: TransitCall?, nameA: String, nameB: String): Boolean {
    if (a == null || b == null) return Place.fold(nameA) == Place.fold(nameB)
    if (a.stopId != null && a.stopId == b.stopId) return true
    return Place.fold(a.name) == Place.fold(b.name) && a.at.distanceTo(b.at) <= SAME_PLACE_METERS
}

/** The minute a ride leaves its first stop by the timetable, or by what is known when there is no timetable. */
private fun timetableDeparture(leg: TransitLeg): Long? =
    leg.scheduledDeparture ?: leg.calls.firstOrNull()?.scheduledDeparture ?: leg.depart ?: leg.calls.firstOrNull()?.departure

/** True when both rides are one run of one line between the same stops. */
internal fun sameTransitRide(a: TransitLeg, b: TransitLeg): Boolean {
    if (a.isWalk || b.isWalk || a.mode != b.mode || a.line != b.line) return false
    if (!sameStop(a.calls.firstOrNull(), b.calls.firstOrNull(), a.fromName, b.fromName)) return false
    if (!sameStop(a.calls.lastOrNull(), b.calls.lastOrNull(), a.toName, b.toName)) return false
    // Two ids from the one timetable name the run exactly: equal or not.
    val obehyA = a.obehyTripId
    val obehyB = b.obehyTripId
    if (obehyA != null && obehyB != null) return obehyA == obehyB
    // From there on only a shared id is proof of the same run; other ids (another provider's
    // for the same run) leave it to the timetable.
    val idA = a.tripId
    val idB = b.tripId
    if (idA != null && idA == idB) return true
    val timeA = timetableDeparture(a) ?: return false
    val timeB = timetableDeparture(b) ?: return false
    return abs(timeA - timeB) <= SAME_RUN_MILLIS
}

/**
 * True when [a] and [b] are the same connection: the same runs boarded at the same stops, in the
 * same order. What a delay did to either of them does not matter, and neither does which of the
 * two providers described it.
 */
internal fun sameTransitTrip(a: TransitTrip, b: TransitTrip): Boolean {
    val ridesA = a.rides
    val ridesB = b.rides
    if (ridesA.isEmpty() || ridesB.isEmpty()) {
        // Nothing ridden (a walk): the same minute between the same names is all there is to go by.
        val timeA = a.depart ?: return false
        val timeB = b.depart ?: return false
        return ridesA.size == ridesB.size && abs(timeA - timeB) <= SAME_RUN_MILLIS &&
            Place.fold(a.legs.firstOrNull()?.fromName ?: "") == Place.fold(b.legs.firstOrNull()?.fromName ?: "") &&
            Place.fold(a.legs.lastOrNull()?.toName ?: "") == Place.fold(b.legs.lastOrNull()?.toName ?: "")
    }
    if (ridesA.size != ridesB.size) return false
    return ridesA.indices.all { sameTransitRide(ridesA[it], ridesB[it]) }
}

/** Two plans made from the same places: each stop of the journey within a short walk of the other's. */
private fun samePlaces(a: List<Place>, b: List<Place>): Boolean =
    a.size == b.size && a.indices.all { a[it].location.distanceTo(b[it].location) <= SAME_PLACE_METERS }

/**
 * True when this saved entry is [trip] as planned through [endpoints] right now. The entry's own
 * copy of the trip is what it is compared by, so it keeps matching across restarts and delays.
 */
internal fun SavedPlan.showsTrip(trip: TransitTrip, endpoints: List<Place>): Boolean {
    if (!transit) return false
    if (!samePlaces(points, endpoints)) return false
    val saved = offlineTrip ?: return showsTripByDeparture(trip)
    return sameTransitTrip(saved, trip)
}

/**
 * For an entry saved before trips were kept with their plan: the same lines, leaving within a
 * delay of each other. Two connections of the same lines are told apart by their headway, so
 * this is only trusted when the lines are known.
 */
private fun SavedPlan.showsTripByDeparture(trip: TransitTrip): Boolean {
    val lines = trip.savedLineKeys()
    if (transitLines.isEmpty() || transitLines != lines) return false
    val mine = transitDeparture ?: return false
    val theirs = trip.depart ?: return false
    return abs(mine - theirs) <= 10 * 60_000L
}

/** True when both entries are one route: the same trip for public transport, the same way for the rest. */
internal fun SavedPlan.samePlanAs(other: SavedPlan): Boolean {
    if (transit != other.transit || !samePlaces(points, other.points)) return false
    if (transit) {
        val mine = offlineTrip
        val theirs = other.offlineTrip
        return if (mine != null && theirs != null) sameTransitTrip(mine, theirs) else showsTripByDeparture(theirs ?: return false)
    }
    return mode == other.mode && outing == other.outing
}
