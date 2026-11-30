package app.kite.core

/** A walking transfer's time after subtracting the required walk from the live connection gap. */
data class TransferTiming(val afterLeg: Int, val station: String, val bufferSeconds: Int, val kind: Kind) {
    enum class Kind { TIGHT, MISSED, CANCELLED }
}

const val DEFAULT_WALKING_PACE = 1.3

fun TransitLeg.walkingSeconds(paceMetersPerSecond: Double?): Double =
    if (paceMetersPerSecond != null && isWalk && distanceMeters > 0) {
        val personalized = distanceMeters / paceMetersPerSecond.coerceIn(0.65, 2.2)
        // Preserve the planner's allowance for stairs, crossings and station entrances.
        personalized + (durationSeconds - distanceMeters / DEFAULT_WALKING_PACE).coerceAtLeast(0.0)
    } else durationSeconds

data class BoardingWait(val readyAt: Long, val departure: Long) {
    val seconds: Double get() = (departure - readyAt) / 1_000.0
}

/** Time at the boarding stop after accounting for delays and walking to the platform. */
fun TransitTrip.boardingWait(index: Int, live: Map<String, TransitLive>): BoardingWait? {
    val leg = legs.getOrNull(index)?.takeUnless { it.isWalk || it.cancelled } ?: return null
    val outgoing = live[leg.tripId]
    if (outgoing?.cancelled == true) return null
    val board = outgoing?.board?.departure ?: leg.depart ?: return null
    val incomingIndex = (index - 1 downTo 0).firstOrNull { !legs[it].isWalk }
    val start = if (incomingIndex == null) depart ?: return null else {
        val incoming = legs[incomingIndex]
        val status = live[incoming.tripId]
        if (incoming.cancelled || status?.cancelled == true) return null
        status?.exit?.arrival ?: incoming.arrive ?: return null
    }
    val walkSeconds = legs.subList((incomingIndex ?: -1) + 1, index).sumOf { it.durationSeconds.coerceAtLeast(0.0) }
    val ready = start + (walkSeconds * 1_000).toLong()
    return BoardingWait(ready, board).takeIf { it.seconds > 0 }
}

data class LeaveCountdown(val leaveAtMillis: Long, val secondsUntilLeave: Long, val firstWalkSeconds: Int)

/**
 * When the person should leave right now to catch the first transit ride of [this] trip,
 * adjusted for their learned walking pace plus a 60s boarding margin.
 */
fun TransitTrip.leaveCountdown(
    nowMillis: Long,
    live: Map<String, TransitLive> = emptyMap(),
    walkingPace: Double? = null,
): LeaveCountdown? {
    val firstRideIndex = legs.indexOfFirst { !it.isWalk && !it.cancelled }
    if (firstRideIndex < 0) return null
    val ride = legs[firstRideIndex]
    val status = live[ride.tripId]
    if (status?.cancelled == true) return null
    val boardAt = status?.board?.departure ?: ride.depart ?: return null
    val walkSeconds = legs.take(firstRideIndex).sumOf { it.walkingSeconds(walkingPace).coerceAtLeast(0.0) }
    val cushionSeconds = if (firstRideIndex > 0) 60.0 else 0.0
    val leaveAt = boardAt - ((walkSeconds + cushionSeconds) * 1_000.0).toLong()
    val deltaSeconds = (leaveAt - nowMillis) / 1_000L
    if (deltaSeconds < -180L || deltaSeconds > 7_200L) return null
    return LeaveCountdown(leaveAt, deltaSeconds, kotlin.math.round(walkSeconds).toInt())
}

fun TransitTrip.transferWarnings(live: Map<String, TransitLive>, walkingPace: Double? = null): List<TransferTiming> {
    val rides = legs.indices.filter { !legs[it].isWalk }
    return rides.zipWithNext().mapNotNull { (a, b) ->
        val incoming = legs[a]
        val outgoing = legs[b]
        val from = live[incoming.tripId]
        val to = live[outgoing.tripId]
        val station = incoming.toName.ifBlank { outgoing.fromName }
        val cancelled = from?.cancelled == true || incoming.cancelled || to?.cancelled == true || outgoing.cancelled
        if (cancelled) return@mapNotNull TransferTiming(a, station, 0, TransferTiming.Kind.CANCELLED)
        val arrival = from?.exit?.arrival ?: incoming.arrive ?: return@mapNotNull null
        val departure = to?.board?.departure ?: outgoing.depart ?: return@mapNotNull null
        val walk = legs.subList(a + 1, b).sumOf { it.walkingSeconds(walkingPace) }
        val buffer = kotlin.math.floor((departure - arrival) / 1000.0 - walk).toInt()
        when {
            buffer < 0 -> TransferTiming(a, station, buffer, TransferTiming.Kind.MISSED)
            buffer < 180 -> TransferTiming(a, station, buffer, TransferTiming.Kind.TIGHT)
            else -> null
        }
    }
}
