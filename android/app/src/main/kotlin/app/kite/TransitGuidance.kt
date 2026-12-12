package app.kite

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*

class TransitGuidance(val trip: TransitTrip, val destination: Place) {
    enum class Phase { WALK, BOARD, RIDE, COMPLETE }
    enum class RideAlert { NONE, MISSED, OFF_ROUTE_WALK, WRONG_VEHICLE, PAST_EXIT }

    var legIndex by mutableIntStateOf(0)
        private set
    val leg: TransitLeg? get() = trip.legs.getOrNull(legIndex)
    var phase by mutableStateOf(Phase.WALK)
        private set
    var walking by mutableStateOf<Navigator?>(null)
    var walkingError by mutableStateOf(false)
    var boarding by mutableStateOf(false)
    var liveDeparture by mutableStateOf<Transitous.Departure?>(null)
    var overviewing by mutableStateOf(false)
    var following by mutableStateOf(true)
    var fix by mutableStateOf<Fix?>(null)
        private set
    var nextStop by mutableStateOf<TransitCall?>(null)
        private set
    var nearExit by mutableStateOf(false)
        private set
    var lastAlongAt by mutableStateOf<Long?>(null)
        private set

    /** GPS-pinned vehicle coordinate snapped onto the active ride path ("Track vehicle on my GPS"). */
    var gpsPinnedPosition by mutableStateOf<LatLng?>(null)
        private set
    var vehicleTrackedByGps by mutableStateOf(false)
        private set

    /** Proactive Publiť-style ride watch alert (missed, off-route walk, wrong vehicle, past exit). */
    var rideAlert by mutableStateOf(RideAlert.NONE)
        private set
    var dismissedAlert by mutableStateOf(RideAlert.NONE)
        private set

    /** Proactive earlier/faster connection detected during walking phase (saves >= 3 min). */
    var fasterWay by mutableStateOf<TransitTrip?>(null)
        private set
    var fasterMinutesSaved by mutableIntStateOf(0)
        private set
    var fasterCheckedLeg = -1

    /** Active alert visible to the UI (respects user dismissal until condition changes). */
    val activeAlert: RideAlert get() = if (rideAlert != dismissedAlert) rideAlert else RideAlert.NONE

    private var tracker: TransitRide? = null
    private var departureMotion: TransitBoarding? = null
    private var toldExit = false
    private var closeFixes = 0
    private var boardedAt = 0L
    private var saidNext: TransitCall? = null
    private var walkingSampleStart: Fix? = null
    private var ridePathCum: DoubleArray = DoubleArray(0)
    private var rideLeadSeconds: Double? = null
    private var peakRideAlong = 0.0
    private var reachedExitZone = false
    private var offRouteWalkCount = 0
    private var wrongVehicleCount = 0

    fun dismissAlert() {
        dismissedAlert = rideAlert
    }

    fun offerFasterWay(alt: TransitTrip, savedMinutes: Int) {
        fasterWay = alt
        fasterMinutesSaved = savedMinutes
    }

    fun dismissFasterWay() {
        fasterWay = null
        fasterMinutesSaved = 0
    }

    fun prepareLeg() {
        nearExit = false
        nextStop = null
        lastAlongAt = null
        walkingError = false
        boarding = false
        liveDeparture = null
        saidNext = null
        following = true
        tracker = null
        toldExit = false
        closeFixes = 0
        walkingSampleStart = null
        gpsPinnedPosition = null
        vehicleTrackedByGps = false
        rideLeadSeconds = null
        ridePathCum = DoubleArray(0)
        peakRideAlong = 0.0
        reachedExitZone = false
        offRouteWalkCount = 0
        wrongVehicleCount = 0
        rideAlert = RideAlert.NONE
        dismissedAlert = RideAlert.NONE
        fasterWay = null
        fasterMinutesSaved = 0
        phase = when (leg?.isWalk) {
            true -> Phase.WALK
            false -> Phase.BOARD
            null -> Phase.COMPLETE
        }
        departureMotion = leg?.takeIf { phase == Phase.BOARD }?.let { ride ->
            (ride.calls.firstOrNull()?.at ?: ride.path.firstOrNull())?.let { TransitBoarding(ride.path, it) }
        }
        fix?.let { shouldAutoBoard(it) }
        if (phase == Phase.BOARD) announce("Board ${leg?.line} at ${leg?.fromName} toward ${leg?.headsign ?: leg?.toName}.")
        if (phase == Phase.COMPLETE) announce("You have arrived at ${destination.name}.")
    }

    fun advance() {
        legIndex++
        prepareLeg()
    }

    fun board(ride: TransitRide) {
        if (phase != Phase.BOARD) return
        boarding = false
        tracker = ride
        boardedAt = System.currentTimeMillis()
        phase = Phase.RIDE
        nextStop = tracker?.next
        following = true
        rideAlert = RideAlert.NONE
        dismissedAlert = RideAlert.NONE
        val path = leg?.path.orEmpty()
        ridePathCum = if (path.size >= 2) Geo.cumulative(path) else DoubleArray(0)
        peakRideAlong = 0.0
        reachedExitZone = false
        wrongVehicleCount = 0
        sayNext(nextStop, scheduled = false)
    }

    fun observe(f: Fix): Boolean {
        fix = f
        val activeLeg = leg
        if (phase == Phase.WALK && activeLeg != null && f.accuracy in 0.0..100.0) {
            val walkPath = walking?.route?.polyline?.takeIf { it.size >= 2 } ?: activeLeg.path
            if (walkPath.size >= 2) {
                val offset = Geo.project(f.coord, walkPath, Geo.cumulative(walkPath)).offset
                val limit = maxOf(85.0, 1.5 * f.accuracy) + 40.0
                if (offset > limit) {
                    offRouteWalkCount++
                    if (offRouteWalkCount >= 2) setAlert(RideAlert.OFF_ROUTE_WALK)
                } else {
                    offRouteWalkCount = 0
                    if (rideAlert == RideAlert.OFF_ROUTE_WALK) clearAlert()
                }
            }
            return false
        }
        if (phase == Phase.BOARD) {
            return false
        }
        val ride = tracker ?: return false
        val update = ride.observe(f.coord, f.accuracy, f.timeMillis)
        lastAlongAt = ride.lastPositionAt
        nextStop = ride.next
        nearExit = ride.nearExit
        // Pin displayed vehicle position directly onto the user's real GPS snapped to the route line.
        if (activeLeg != null && activeLeg.path.size >= 2 && f.accuracy in 0.0..100.0) {
            if (ridePathCum.size != activeLeg.path.size) ridePathCum = Geo.cumulative(activeLeg.path)
            val proj = Geo.project(f.coord, activeLeg.path, ridePathCum)
            if (proj.offset <= 160.0) {
                gpsPinnedPosition = Geo.point(activeLeg.path, proj.along, ridePathCum)
                vehicleTrackedByGps = true
                if (proj.along > peakRideAlong) peakRideAlong = proj.along
                updateRideLead(activeLeg, proj.along, f.timeMillis)
                wrongVehicleCount = 0
                if (rideAlert == RideAlert.WRONG_VEHICLE) clearAlert()
            } else {
                vehicleTrackedByGps = false
            }
            // Proactive "Wrong vehicle?" detection: moving >= 3 m/s and > 300 m off path OR >= 300 m backwards.
            val movingFast = f.speedKnown && f.speed >= 3.0
            val offPath = movingFast && proj.offset > 300.0
            val backwards = f.speedKnown && f.speed >= 2.5 && peakRideAlong - proj.along >= 300.0
            if (offPath || backwards) {
                wrongVehicleCount++
                if (wrongVehicleCount >= 2) setAlert(RideAlert.WRONG_VEHICLE)
            } else if (proj.offset < 180.0) {
                wrongVehicleCount = 0
            }
            // Proactive "Past your exit stop?" detection: entered < 250 m of exit stop, then moved > 400 m away at >= 3.5 m/s.
            val exitAt = activeLeg.calls.lastOrNull()?.at ?: activeLeg.path.lastOrNull()
            if (exitAt != null) {
                val distToExit = f.coord.distanceTo(exitAt)
                if (distToExit < 250.0) reachedExitZone = true
                if (reachedExitZone && distToExit > 400.0 && f.speedKnown && f.speed >= 3.5) {
                    setAlert(RideAlert.PAST_EXIT)
                }
            }
        }
        if (update.exitApproach && !toldExit) {
            warnExit(scheduled = false)
        } else if (update.nextChanged) sayNext(nextStop, scheduled = false)
        closeFixes = if (nearExit && f.accuracy in 0.0..75.0) closeFixes + 1 else 0
        return closeFixes >= 2 && (!f.speedKnown || f.speed < 4)
    }

    private fun updateRideLead(activeLeg: TransitLeg, alongMeters: Double, nowMs: Long) {
        val dep = activeLeg.depart ?: return
        val arr = activeLeg.arrive ?: return
        val total = ridePathCum.lastOrNull()?.takeIf { it > 10.0 } ?: return
        if (arr <= dep) return
        val frac = (alongMeters / total).coerceIn(0.0, 1.0)
        val schedAtAlong = dep + ((arr - dep) * frac).toLong()
        val leadSec = (schedAtAlong - nowMs) / 1000.0
        rideLeadSeconds = rideLeadSeconds?.let { it * 0.7 + leadSec * 0.3 } ?: leadSec
    }

    private fun setAlert(alert: RideAlert) {
        if (rideAlert != alert) {
            rideAlert = alert
            if (dismissedAlert != alert) {
                when (alert) {
                    RideAlert.WRONG_VEHICLE -> announce(kt("You seem to be off the vehicle's route. Check if you are on the right line.", "Zdá se, že jedeš mimo trasu linky. Zkontroluj, zda jsi ve správném spoji."))
                    RideAlert.PAST_EXIT -> announce(kt("You may have passed your exit stop.", "Možná jsi přejel svou výstupní zastávku."))
                    else -> {}
                }
            }
        }
    }

    private fun clearAlert() {
        rideAlert = RideAlert.NONE
        dismissedAlert = RideAlert.NONE
    }

    fun shouldAutoBoard(f: Fix): Boolean {
        if (phase != Phase.BOARD || boarding || f.ageMs !in 0..15_000) return false
        return departureMotion?.observe(f.coord, f.accuracy, f.speed, f.course, f.timeMillis, liveDeparture?.time ?: leg?.depart) == true
    }

    fun scheduledNext(time: Long, live: TransitLive? = null) = tracker?.scheduledNext(time, live)

    fun tick(now: Long, live: TransitLive?) {
        val activeLeg = leg ?: return
        // Proactive MISSED connection check while waiting at boarding stop.
        if (phase == Phase.BOARD) {
            val expectedDep = live?.board?.departure ?: liveDeparture?.time ?: activeLeg.depart
            val boardStopAt = activeLeg.calls.firstOrNull()?.at ?: activeLeg.path.firstOrNull()
            val remotePos = live?.position
            val remoteFar = remotePos == null || (boardStopAt != null && remotePos.distanceTo(boardStopAt) > 550.0)
            if (expectedDep != null && now > expectedDep + 120_000L && remoteFar) {
                setAlert(RideAlert.MISSED)
            } else if (rideAlert == RideAlert.MISSED) {
                clearAlert()
            }
            return
        }
        if (phase != Phase.RIDE) return
        // Tunnel / underground GPS coasting using remembered RideLead offset.
        val lastFixAt = lastAlongAt ?: boardedAt
        if (now - lastFixAt > 20_000L) {
            vehicleTrackedByGps = false
            val lead = rideLeadSeconds
            val dep = activeLeg.depart
            val arr = activeLeg.arrive
            if (lead != null && dep != null && arr != null && arr > dep && ridePathCum.size == activeLeg.path.size && activeLeg.path.size >= 2) {
                val total = ridePathCum.last()
                val effectiveNow = now + (lead * 1000.0).toLong()
                val frac = ((effectiveNow - dep).toDouble() / (arr - dep).toDouble()).coerceIn(0.0, 1.0)
                gpsPinnedPosition = Geo.point(activeLeg.path, total * frac, ridePathCum)
            }
        }
        if (live?.cancelled == true || now - lastFixAt <= 25_000) return
        val next = scheduledNext(now, live)
        val exit = activeLeg.calls.lastOrNull()
        val arrival = live?.exit?.arrival ?: exit?.arrival ?: activeLeg.arrive
        if (next != null && next == exit && arrival != null && arrival - now in 0..75_000) warnExit(scheduled = true)
        else sayNext(next, scheduled = true)
    }

    fun sampleWalkingPace(f: Fix): Double? {
        if (phase != Phase.WALK || f.ageMs !in 0..5_000 || f.accuracy !in 0.0..18.0 || f.speed !in 0.65..2.2) {
            walkingSampleStart = null
            return null
        }
        val from = walkingSampleStart ?: run { walkingSampleStart = f; return null }
        val seconds = (f.elapsedMs - from.elapsedMs) / 1000.0
        if (seconds < 18) return null
        walkingSampleStart = f
        if (seconds > 40 || from.coord.distanceTo(f.coord) / seconds < 0.5) return null
        return (f.speed + from.speed) / 2
    }

    private fun warnExit(scheduled: Boolean) {
        if (toldExit) return
        val stop = leg?.toName?.takeIf(String::isNotBlank) ?: return
        toldExit = true
        val text = if (scheduled) kt("Scheduled exit coming up at $stop.", "Blíží se plánovaný výstup na zastávce $stop.")
            else kt("Get off at the next stop, $stop.", "Vystupuješ na příští zastávce: $stop.")
        announce(text)
        if (AppSettings.transitExitAlerts) {
            TransitReminders.exit(text)
            DriveService.show(KiteApp.app, kt("Get off next stop!", "Vystupuješ na příští zastávce!"), stop)
            vibrateExitAlert()
        }
    }

    private fun vibrateExitAlert() {
        runCatching {
            val ctx = KiteApp.app
            val vibrator = if (android.os.Build.VERSION.SDK_INT >= 31) {
                ctx.getSystemService(android.os.VibratorManager::class.java)?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                ctx.getSystemService(android.os.Vibrator::class.java)
            } ?: return
            if (!vibrator.hasVibrator()) return
            val pattern = longArrayOf(0L, 260L, 140L, 320L)
            if (android.os.Build.VERSION.SDK_INT >= 26) {
                vibrator.vibrate(android.os.VibrationEffect.createWaveform(pattern, -1))
            } else {
                @Suppress("DEPRECATION")
                vibrator.vibrate(pattern, -1)
            }
        }
    }

    private fun sayNext(call: TransitCall?, scheduled: Boolean) {
        if (call == null || call == saidNext) return
        saidNext = call
        announce(if (scheduled) kt("Scheduled next stop, ${call.name}.", "Podle jízdního řádu následuje zastávka ${call.name}.")
            else kt("Next stop, ${call.name}.", "Příští zastávka ${call.name}."))
    }

    private fun announce(text: String) {
        if (AppSettings.voice && !AppSettings.voiceAlertsOnly && !Voice.onCall) Voice.say(text)
    }
}
