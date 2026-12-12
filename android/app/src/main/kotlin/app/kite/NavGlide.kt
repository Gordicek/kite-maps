package app.kite

import android.view.Choreographer
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.kite.core.*
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.Point
import kotlin.math.*

/**
 * Moves the navigation arrow and the camera every screen frame instead of once per GPS fix.
 * Between fixes it keeps the arrow rolling along the route at the current speed, then eases
 * onto each new fix, so driving looks smooth like Google Maps or Waze.
 */
class NavGlide : Choreographer.FrameCallback {
    var map: MapLibreMap? = null
        set(value) {
            if (field === value) return
            field = value
            if (value == null && cameraOutput == null) pauseFrames()
            else if (nav != null) start()
        }
    var mapTouched = false
    var mapGestureMoved = false
    var onMapPuck: ((Feature?) -> Unit)? = null
    var onRouteAlong: ((Double?) -> Unit)? = null
    var cameraOutput: ((CameraPosition, Boolean) -> Unit)? = null
    private var lastCamera: CameraPosition? = null
    private var cameraVerified = false
    private var centeredViewport = false
    private var waitingForCameraAnchor = false
    private var zoomEntryAt = 0L
    private var entryFrom: CameraPosition? = null
    val flyingToArrow: Boolean get() = entryFrom != null
    private var viewportInsetsBlend by mutableFloatStateOf(1f)
    var navSheetProgress by mutableFloatStateOf(0f); private set
    private var navSheetHeightDp by mutableFloatStateOf(0f)
    private var surfaceVisible = false

    fun setNavSheet(progress: Float, expandedHeightDp: Float) {
        val clamped = progress.coerceIn(0f, 1f)
        val height = expandedHeightDp.coerceAtLeast(0f)
        if (abs(navSheetProgress - clamped) < 0.0005f && abs(navSheetHeightDp - height) < 0.5f) return
        navSheetProgress = clamped
        navSheetHeightDp = height
        if (nav?.following == true && !mapTouched && shownCoord != null) {
            step(0.0)
        }
    }

    fun setSurfaceVisible(visible: Boolean) {
        if (surfaceVisible == visible) return
        surfaceVisible = visible
        if (visible && nav != null) {
            restoreFollowingCamera()
            start()
        } else {
            mapTouched = false
            mapGestureMoved = false
            pauseFrames()
        }
    }

    /** If the SDK cannot restore the padded camera, use a plain camera aimed at the same GPS fix. */
    fun recoverWithCenteredViewport(): Boolean {
        if (centeredViewport || nav?.following != true || mapTouched) return false
        centeredViewport = true
        waitingForCameraAnchor = false
        viewportInsetsBlend = 1f
        navSheetProgress = 0f
        navSheetHeightDp = 0f
        lastCamera = null
        step(0.016)
        return true
    }

    fun markerY(height: Float, compact: Boolean = false): Float =
        carY(height, carNorth, compact, centeredViewport, viewportInsetsBlend, navSheetProgress, navSheetHeightDp)
    private var phoneHeading: Double? = null
    private var headingOnScreen: Double? = null
    var useMapMarker = false
        set(value) {
            if (field == value) return
            field = value
            puckPushed = null
        }
    private var publishedPuck: Feature? = null

    fun replayPuck() { publishPuck(publishedPuck) }

    private var manualZoomTarget = 1.0
    private var manualZoomFiltered = 1.0
    private var manualZoomShown = 1.0

    fun setManualZoomScale(scale: Double) {
        val clamped = scale.coerceIn(0.03, 5.0)
        if (abs(manualZoomTarget - clamped) < 1e-6 && shownCoord != null) return
        manualZoomTarget = clamped
        if (shownCoord == null) {
            manualZoomFiltered = clamped
            manualZoomShown = clamped
        }
        // Never reset lastFrame or interrupt a running Choreographer loop (resetting lastFrame forced dt=0 teleports on every GPS fix!).
        if (nav != null && !running) start()
    }

    fun setPhoneHeading(value: Double?) {
        if (phoneHeading == value) return
        phoneHeading = value
        if (nav != null) start()
    }

    fun markCameraVerified(verified: Boolean) {
        cameraVerified = verified
        if (verified) waitingForCameraAnchor = false
        if (!verified) carOnScreen = false
    }
    val followingCamera: CameraPosition?
        get() = lastCamera.takeIf { nav?.following == true }

    fun resize(width: Float, height: Float) {
        if (widthDp == width && heightDp == height) return
        widthDp = width
        heightDp = height
        if (nav?.following == true && !mapTouched) {
            lastCamera = null
            cameraVerified = false
            step(0.016)
        }
    }

    fun restoreFollowingCamera() {
        if (nav?.following != true || mapTouched) return
        if (centeredViewport) {
            centeredViewport = false
            waitingForCameraAnchor = false
            viewportInsetsBlend = 1f
            lastCamera = null
        }
        if (flyingToArrow) step(0.0)
        val camera = lastCamera
        if (camera == null) step(0.0) else outputCamera(camera, synchronize = true)
    }

    fun smoothRecenter(from: CameraPosition?) {
        centeredViewport = false
        waitingForCameraAnchor = false
        viewportInsetsBlend = 1f
        mapTouched = false
        mapGestureMoved = false
        lastCamera = null
        cameraVerified = false
        carOnScreen = false
        if (from != null) {
            entryFrom = from
            zoomEntryAt = System.nanoTime()
        } else {
            entryFrom = null
            zoomEntryAt = 0L
        }
    }

    fun recenter() {
        zoomEntryAt = 0L
        entryFrom = null
        centeredViewport = false
        waitingForCameraAnchor = false
        viewportInsetsBlend = 1f
        mapTouched = false
        mapGestureMoved = false
        lastCamera = null
        cameraVerified = false
        carOnScreen = false
    }
    /** The map's height in dp. */
    var heightDp = 800f
    var compactViewport = false
    var widthDp = 400f
    /**
     * True while the camera follows the car: the car then always sits at the same spot on screen,
     * so the navigation screen draws it there itself (steady, never fading) instead of the map.
     */
    var carOnScreen by mutableStateOf(false); private set
    private var puckOnMap = false
    private var puckPushedAt = 0L
    private var puckPushed: LatLng? = null
    private var puckPushedBearing = 0.0
    private var puckPushedMarker = DriveMarker.ARROW

    companion object {
        /** Where the car sits on screen while following: 70% of the way down. */
        const val TOP_FRACTION = 0.7f
        fun bottomInset(height: Float, compact: Boolean = false): Float =
            if (compact) height * 0.10f else min(170f, height * 0.34f)
        fun topInset(height: Float, compact: Boolean = false): Float {
            if (compact) return height * 0.49f
            val viewport = min(height, max(48f, height * 0.10f))
            return min(height * TOP_FRACTION, max(0f, height - bottomInset(height) - viewport))
        }
        fun effectiveInsets(
            height: Float,
            north: Float = 0f,
            compact: Boolean = false,
            sheetProgress: Float = 0f,
            sheetHeightDp: Float = 0f,
        ): Pair<Float, Float> {
            val baseBottom = bottomInset(height, compact)
            val baseTop = topInset(height, compact) * (if (compact) 1f else 1f - north)
            val p = sheetProgress.coerceIn(0f, 1f)
            if (p <= 0.001f || sheetHeightDp <= 0f) return baseTop to baseBottom
            val maxBottom = max(baseBottom, height * 0.62f)
            val expandedBottom = (sheetHeightDp + 16f).coerceIn(baseBottom, maxBottom)
            val visibleAbove = max(80f, height - expandedBottom)
            val expandedTop = min(baseTop, max(0f, visibleAbove * 0.42f))
            val top = baseTop + (expandedTop - baseTop) * p
            val bottom = baseBottom + (expandedBottom - baseBottom) * p
            return top to bottom
        }
        /** The car's height on a screen [height] dp tall, matching the camera's padded center. */
        fun carY(
            height: Float,
            north: Float = 0f,
            compact: Boolean = false,
            centered: Boolean = false,
            insetsBlend: Float = 1f,
            sheetProgress: Float = 0f,
            sheetHeightDp: Float = 0f,
        ): Float {
            if (centered) {
                val extraBottom = min(height * 0.62f, sheetHeightDp * sheetProgress.coerceIn(0f, 1f))
                return (height - extraBottom) / 2f
            }
            val (top, bottom) = effectiveInsets(height, north, compact, sheetProgress, sheetHeightDp)
            return (height + (top - bottom) * insetsBlend) / 2f
        }
        const val PUCK = "vela-puck"

        internal fun shortestTurn(from: Double, to: Double): Double = ((to - from + 540) % 360) - 180

        internal fun isNearGuidanceCamera(
            actual: LatLng, expected: LatLng, actualZoom: Double, expectedZoom: Double,
        ): Boolean = actual.distanceTo(expected) <= 25.0 && abs(actualZoom - expectedZoom) <= 0.35

        internal fun matchesArrowPosition(
            x: Double, y: Double, width: Int, height: Int, padding: DoubleArray?, tolerance: Double,
        ): Boolean {
            if (x !in 0.0..width.toDouble() || y !in 0.0..height.toDouble()) return false
            val left = padding?.getOrNull(0) ?: 0.0
            val top = padding?.getOrNull(1) ?: 0.0
            val right = padding?.getOrNull(2) ?: 0.0
            val bottom = padding?.getOrNull(3) ?: 0.0
            return abs(x - (width + left - right) / 2) <= tolerance &&
                abs(y - (height + top - bottom) / 2) <= tolerance
        }

        /** The first frame always uses navigation scale at GPS, regardless of the previous map. */
        internal fun entryAcross(targetAcross: Double, progress: Double): Double {
            return targetAcross + min(320.0, targetAcross * 0.52) * (1 - entryEase(progress))
        }

        internal fun entryDurationMs(routeMeters: Double): Long =
            950L + ((routeMeters - 28_000.0) / 140.0).coerceIn(0.0, 650.0).toLong()

        internal fun entryEase(progress: Double): Double {
            val t = progress.coerceIn(0.0, 1.0)
            return t * t * (3.0 - 2.0 * t)
        }

        internal fun entryCenter(from: LatLng, arrow: LatLng, weight: Double): LatLng {
            val lngDelta = (arrow.lng - from.lng + 540.0) % 360.0 - 180.0
            return LatLng(from.lat + (arrow.lat - from.lat) * weight,
                (from.lng + lngDelta * weight + 540.0) % 360.0 - 180.0)
        }

        internal fun entryTiltWeight(progress: Double, durationMs: Long): Double =
            if (durationMs <= 950L) entryEase(progress) else entryEase((progress - 0.30) / 0.70)

        internal fun easePitch(current: Double, target: Double, dt: Double, takingOff: Boolean): Double {
            val value = current + (target - current) * (1 - exp(-dt / if (takingOff) 0.42 else 0.29))
            return if (abs(target - value) < 0.12) target else value
        }

        internal fun canStartGuidance(ageMs: Long, accuracy: Double): Boolean =
            accuracy in 0.0..120.0 && (ageMs in 0..18_000 || ageMs in 0..60_000 && accuracy <= 35.0)

        internal fun reliableFix(ageMs: Long, accuracy: Double): Boolean =
            ageMs in 0..5_000 && accuracy in 0.0..45.0

        internal fun shouldReanchorAfterStartup(firstReliableFix: Boolean, distance: Double, accuracy: Double): Boolean =
            firstReliableFix && distance > max(45.0, accuracy * 2)

        internal fun resolveNavigationBearing(
            onRoute: Boolean,
            roadHeading: Double,
            gpsCourse: Double,
            speedMps: Double,
            accuracyMeters: Double,
            currentBearing: Double,
        ): Double = when {
            onRoute -> roadHeading
            gpsCourse >= 0.0 && speedMps >= 2.2 && accuracyMeters <= 30.0 -> gpsCourse
            else -> currentBearing
        }

        internal fun stabilizedCarTurn(
            cameraBearing: Double,
            markerBearing: Double,
            northBlend: Double,
            compassActive: Boolean,
            onRoute: Boolean,
        ): Float {
            val raw = shortestTurn(cameraBearing, markerBearing)
            return if (northBlend < 0.05 && !compassActive && onRoute && abs(raw) < 1.2) 0f else raw.toFloat()
        }
    }

    private var nav: Navigator? = null
    private var running = false
    private var lastFrame = 0L

    private var fixAt = 0L
    private var fixAlong = 0.0
    private var fixCoord = LatLng(0.0, 0.0)
    private var fixBearing = 0.0
    private var fixSpeed = 0.0
    private var fixCourse = -1.0
    private var fixAccuracy = 999.0
    private var awaitingAccurateFix = false
    private var onRoute = false
    private var line: List<LatLng> = emptyList()
    private var cum = DoubleArray(1)
    private var targetAcross = 600.0
    private var filteredAcross = 600.0
    private var targetPitch = 50.0
    private var takeoffUntil = 0L
    /** 3D, 2D or north up, from the map button. */
    var look = MapLook.TILTED
    /** 0 facing the way you go, 1 north up; eased so a tap turns the map rather than jumping. */
    private var northBlend = 0.0

    /**
     * For the car drawn on screen: its position, heading relative to the camera, and tilt.
     * Read inside drawing lambdas, so each frame only redraws the car.
     */
    var carNorth by mutableFloatStateOf(0f); private set
    var carTurn by mutableFloatStateOf(0f); private set
    var carSquash by mutableFloatStateOf(0.64f); private set

    private var shownAlong: Double? = null
    val visualAlong: Double? get() = shownAlong
    private var shownCoord: LatLng? = null
    val visualPosition: LatLng? get() = shownCoord
    private var shownBearing = 0.0
    private var markerBearing = 0.0
    private var shownAcross = 600.0
    private var shownPitch = 50.0

    /** Called on every GPS fix while navigating. */
    fun fix(n: Navigator, loc: Fix, across: Double, pitch: Double, animateEntry: Boolean = true,
            flyFrom: CameraPosition? = null) {
        val starting = nav !== n
        val reliable = reliableFix(loc.ageMs, loc.accuracy)
        val newlyLocated = !starting && shownCoord?.let {
            shouldReanchorAfterStartup(awaitingAccurateFix && reliable, it.distanceTo(loc.coord), loc.accuracy)
        } == true
        if (starting) {
            centeredViewport = false
            waitingForCameraAnchor = true
            viewportInsetsBlend = 0f
            awaitingAccurateFix = !reliable
        }
        else if (reliable) awaitingAccurateFix = false
        if (starting || newlyLocated) {
            if (n.following) recenter()
            shownCoord = null
            shownAlong = null
            puckPushed = null
        }
        nav = n
        val p = n.progress
        val poly = n.route.polyline
        if (poly !== line) {
            line = poly
            cum = Geo.cumulative(poly)
            shownAlong = null
        }
        val snapDistance = when {
            n.route.mode == TravelMode.WALK -> 14
            starting || newlyLocated -> 16
            else -> 32
        }
        onRoute = !n.paused && (p?.let {
            !it.offRoute && it.offsetMeters < snapDistance &&
                (!loc.courseKnown || loc.speed < 3 || Geo.diff(loc.course, it.routeBearing) < 105)
        } ?: false)
        fixAt = System.nanoTime()
        fixAlong = p?.alongMeters ?: 0.0
        fixCoord = loc.coord
        fixSpeed = if (loc.speed > 0.5) loc.speed else 0.0
        fixAccuracy = loc.accuracy
        fixCourse = if (loc.courseKnown && loc.speed >= 2.0 && loc.accuracy <= 35.0) loc.course else -1.0
        fixBearing = if (fixCourse >= 0) fixCourse else (p?.routeBearing ?: shownBearing)
        targetAcross = across
        targetPitch = pitch
        if (shownCoord == null) {
            shownAlong = if (onRoute) fixAlong else null
            shownCoord = if (onRoute) coord(fixAlong) else fixCoord
            shownBearing = if (onRoute) roadBearing(fixAlong, behind = 4.0, ahead = 22.0) else fixBearing
            markerBearing = if (onRoute) roadBearing(fixAlong, behind = 3.0, ahead = 14.0) else fixBearing
            shownAcross = across
            filteredAcross = across
            if (starting && animateEntry) {
                entryFrom = flyFrom?.takeIf { it.target?.kite()?.isWebMercatorCoordinate() == true && it.zoom.isFinite() }
                zoomEntryAt = fixAt
            }
            val lift = starting && animateEntry && !flyingToArrow && look == MapLook.TILTED && pitch > 1
            shownPitch = if (lift) 0.0 else pitch
            takeoffUntil = if (lift) System.nanoTime() + 1_500_000_000L else 0L
            northBlend = if (look == MapLook.NORTH) 1.0 else 0.0
        }
        // Establish the GPS camera synchronously, even before a new surface or frame callback exists.
        // A renderer which attaches later can then use the same camera instead of its browse default.
        if (n.following && (starting || newlyLocated || lastCamera == null)) step(0.0)
        if (map != null || cameraOutput != null) start()
    }

    private fun pauseFrames() {
        if (running) Choreographer.getInstance().removeFrameCallback(this)
        running = false
        lastFrame = 0
    }

    fun stop() {
        pauseFrames()
        nav = null
        zoomEntryAt = 0L
        entryFrom = null
        shownAlong = null
        shownCoord = null
        takeoffUntil = 0L
        waitingForCameraAnchor = false
        viewportInsetsBlend = 1f
        navSheetProgress = 0f
        navSheetHeightDp = 0f
        lastCamera = null
        cameraVerified = false
        carOnScreen = false
        phoneHeading = null
        headingOnScreen = null
        clearPuck()
        onRouteAlong?.invoke(null)
        puckOnMap = false
        puckPushed = null
    }

    private fun clearPuck() {
        puckPushed = null
        publishPuck(null)
    }

    private fun publishPuck(marker: Feature?) {
        publishedPuck = marker
        val output = onMapPuck
        if (output != null) {
            output(marker)
        } else {
            val source = map?.style?.getSource(PUCK) as? GeoJsonSource
            if (marker == null) source?.setGeoJson(org.maplibre.geojson.FeatureCollection.fromFeatures(emptyList()))
            else source?.setGeoJson(marker)
        }
    }

    private fun start() {
        if (running || !surfaceVisible || map == null && cameraOutput == null) return
        running = true
        lastFrame = 0
        Choreographer.getInstance().postFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dt = if (lastFrame == 0L) 0.0 else min(0.1, (frameTimeNanos - lastFrame) / 1e9)
        lastFrame = frameTimeNanos
        step(dt)
        if (running) {
            val stationary = zoomEntryAt == 0L && !waitingForCameraAnchor && viewportInsetsBlend >= 0.999f &&
                fixSpeed <= 0.5 && abs(shownPitch - targetPitch) < 0.15 &&
                abs(northBlend - if (look == MapLook.NORTH) 1.0 else 0.0) < 0.005 &&
                abs(shownAcross - targetAcross) < 1 &&
                abs(manualZoomShown - manualZoomTarget) < 0.001
            val choreographer = Choreographer.getInstance()
            if (stationary) choreographer.postFrameCallbackDelayed(this, 48L)
            else choreographer.postFrameCallback(this)
        }
    }

    private fun step(dt: Double) {
        val n = nav ?: run { pauseFrames(); return }
        val ahead = fixSpeed * min(2.0, max(0.0, (System.nanoTime() - fixAt) / 1e9))
        val k = if (dt == 0.0) 1.0 else 1 - exp(-dt / 0.35)

        val coordNow: LatLng
        var bearingTarget = fixBearing
        var roadMarkerHeading = fixBearing
        if (onRoute && line.isNotEmpty()) {
            val want = min(fixAlong + ahead, cum.last())
            var along = shownAlong ?: want
            if (abs(want - along) > 150) along = want
            val next = along + (want - along) * k
            along = if (next < along && along - want < 15) along else next
            shownAlong = along
            coordNow = coord(along)
            bearingTarget = if (fixSpeed <= 0.5 && dt > 0.0) shownBearing else roadBearing(along, behind = 4.0, ahead = 22.0)
            roadMarkerHeading = if (fixSpeed <= 0.5 && dt > 0.0) markerBearing else roadBearing(along, behind = 3.0, ahead = 14.0)
        } else {
            shownAlong = null
            var want = fixCoord
            if (fixCourse >= 0) want = moved(fixCoord, ahead, fixCourse)
            val from = shownCoord ?: want
            coordNow = if (from.distanceTo(want) > 200) want
            else LatLng(from.lat + (want.lat - from.lat) * k, from.lng + (want.lng - from.lng) * k)
        }
        // A brief loss of road matching must not teleport the visible puck onto a side road.
        val former = shownCoord
        val shown = if (former != null && dt > 0) {
            val gap = former.distanceTo(coordNow)
            val limit = max(10.0, fixSpeed * 1.65) * dt
            if (gap > limit) {
                val t = limit / gap
                LatLng(former.lat + (coordNow.lat - former.lat) * t,
                    ((former.lng + shortestTurn(former.lng, coordNow.lng) * t + 540) % 360) - 180)
            } else coordNow
        } else coordNow
        shownCoord = shown
        val markerGoal = resolveNavigationBearing(
            onRoute = onRoute,
            roadHeading = roadMarkerHeading,
            gpsCourse = fixCourse,
            speedMps = fixSpeed,
            accuracyMeters = fixAccuracy,
            currentBearing = markerBearing,
        )
        markerBearing = (markerBearing + shortestTurn(markerBearing, markerGoal) *
            (if (dt == 0.0) 1.0 else 1 - exp(-dt / 0.22)) + 360) % 360
        shownBearing = (shownBearing + shortestTurn(shownBearing, bearingTarget) *
            (if (dt == 0.0) 1.0 else 1 - exp(-dt / 0.34)) + 360) % 360
        // Double-filtered S-curve zoom glide for both automatic turn-approach zoom and manual +/- taps
        // so zoom buttons start and settle silky smooth with zero abrupt jump.
        if (dt == 0.0) {
            filteredAcross = targetAcross
            shownAcross = targetAcross
            manualZoomFiltered = manualZoomTarget
            manualZoomShown = manualZoomTarget
        } else {
            val zoomingIn = targetAcross < shownAcross
            val preTime = if (zoomingIn) 0.55 else 1.10
            val postTime = if (zoomingIn) 0.85 else 1.65
            filteredAcross += (targetAcross - filteredAcross) * (1 - exp(-dt / preTime))
            shownAcross += (filteredAcross - shownAcross) * (1 - exp(-dt / postTime))
            manualZoomFiltered += (manualZoomTarget - manualZoomFiltered) * (1 - exp(-dt / 0.11))
            manualZoomShown += (manualZoomFiltered - manualZoomShown) * (1 - exp(-dt / 0.14))
            if (abs(manualZoomTarget - manualZoomShown) < 0.0005 && abs(manualZoomTarget - manualZoomFiltered) < 0.0005) {
                manualZoomFiltered = manualZoomTarget
                manualZoomShown = manualZoomTarget
            }
        }
        val durationMs = if (zoomEntryAt == 0L) 0L else entryDurationMs(n.route.distanceMeters)
        val now = System.nanoTime()
        val entryProgress = if (durationMs == 0L) 1.0 else
            ((now - zoomEntryAt) / (durationMs * 1_000_000.0)).coerceIn(0.0, 1.0)
        if (!waitingForCameraAnchor) {
            val pitch = if (entryProgress < 1.0 && takeoffUntil != 0L) {
                targetPitch * entryTiltWeight(entryProgress, durationMs)
            } else targetPitch
            shownPitch = easePitch(shownPitch, pitch, dt, now < takeoffUntil)
            val blend = viewportInsetsBlend + (1f - viewportInsetsBlend) * (1 - exp(-dt / 0.15)).toFloat()
            viewportInsetsBlend = if (blend > 0.995f) 1f else blend
        }

        if (n.following && cameraVerified && !flyingToArrow && !useMapMarker) {
            if (!carOnScreen) carOnScreen = true
            if (puckOnMap) { clearPuck(); puckOnMap = false }
        } else {
            if (!n.following) {
                lastCamera = null
                cameraVerified = false
            }
            if (carOnScreen) carOnScreen = false
            // On the map, moved only now and then: each new spot makes the map fade the arrow in again.
            val last = puckPushed
            val turned = abs(shortestTurn(puckPushedBearing, markerBearing))
            val markerStyle = if (n.route.mode == TravelMode.DRIVE) AppSettings.driveMarker else DriveMarker.ARROW
            val puckInterval = if (cameraOutput != null) 33_000_000L else 80_000_000L
            val puckDistance = if (cameraOutput != null) 0.5 else 1.5
            val puckTurn = if (cameraOutput != null) 1.0 else 2.5
            if (last == null || now - puckPushedAt > puckInterval ||
                last.distanceTo(shown) > puckDistance || turned > puckTurn || puckPushedMarker != markerStyle) {
                val marker = Feature.fromGeometry(Point.fromLngLat(shown.lng, shown.lat))
                    .apply {
                        addNumberProperty("bearing", markerBearing)
                        addStringProperty("icon", markerStyle.mapSprite)
                    }
                publishPuck(marker)
                puckPushedMarker = markerStyle
                puckPushed = shown; puckPushedAt = now; puckPushedBearing = markerBearing; puckOnMap = true
            }
        }
        val compass = phoneHeading
        val northTarget = if (look == MapLook.NORTH && compass == null) 1.0 else 0.0
        northBlend += (northTarget - northBlend) * (if (dt == 0.0) 1.0 else 1 - exp(-dt / 0.3))
        if (abs(northTarget - northBlend) < 0.001) northBlend = northTarget
        val completedFlight = flyingToArrow && entryProgress >= 1.0
        if (entryProgress >= 1.0) {
            zoomEntryAt = 0L
            entryFrom = null
        }
        if (n.following && !mapTouched) {
            val d = KiteApp.app.resources.displayMetrics.density.toDouble()
            // North up: the map turns to face north and the car moves up to the middle, as the road
            // ahead can be any way round. Otherwise it faces the way you go with the car low down.
            val routeHeading = (shownBearing + shortestTurn(shownBearing, 0.0) * northBlend + 360) % 360
            val wantedHeading = compass ?: routeHeading
            val lastHeading = headingOnScreen ?: lastCamera?.bearing ?: wantedHeading
            val heading = if (compass == null && headingOnScreen == null) routeHeading else
                (lastHeading + shortestTurn(lastHeading, wantedHeading) * (1 - exp(-dt / 0.13)) + 360) % 360
            headingOnScreen = heading.takeIf { compass != null || abs(shortestTurn(heading, wantedHeading)) >= 0.3 }
            carNorth = northBlend.toFloat()
            carSquash = (1 - 0.22 * (shownPitch / 50.0).coerceIn(0.0, 1.0)).toFloat()
            // A pitched camera sees farther than the same zoom flat: zoom in slightly closer for clearer turns.
            val effectiveAcross = (entryAcross(shownAcross, if (flyingToArrow) 1.0 else entryProgress) * manualZoomShown).coerceIn(22.0, 25_000.0)
            val across = if (compactViewport) max(54.0, effectiveAcross * 0.42) else effectiveAcross
            val zoom = (MapCam.zoomFor(across, shown.lat, widthDp) + 0.45).coerceAtMost(21.5)
            val (effTop, effBottom) = effectiveInsets(
                height = heightDp,
                north = northBlend.toFloat(),
                compact = compactViewport,
                sheetProgress = navSheetProgress,
                sheetHeightDp = navSheetHeightDp,
            )
            val top = if (centeredViewport) 0.0 else effTop.toDouble() * d * viewportInsetsBlend
            val bottom = if (centeredViewport) {
                min(heightDp * 0.62f, navSheetHeightDp * navSheetProgress.coerceIn(0f, 1f)).toDouble() * d
            } else {
                effBottom.toDouble() * d * viewportInsetsBlend
            }
            val approach = entryFrom
            val camera = if (approach == null) {
                CameraPosition.Builder().target(shown.ml()).zoom(zoom).tilt(shownPitch).bearing(heading)
                    .padding(0.0, top, 0.0, bottom).build()
            } else {
                val weight = entryEase(entryProgress)
                val center = approach.target!!.kite()
                val padding = approach.padding ?: DoubleArray(4)
                CameraPosition.Builder().target(entryCenter(center, shown, weight).ml())
                    .zoom(approach.zoom + (zoom - approach.zoom) * weight)
                    .tilt(approach.tilt + (shownPitch - approach.tilt) * entryTiltWeight(entryProgress, durationMs))
                    .bearing((approach.bearing + shortestTurn(approach.bearing, heading) * weight + 360.0) % 360.0)
                    .padding(padding[0] * (1 - weight), padding[1] + (top - padding[1]) * weight,
                        padding[2] * (1 - weight), padding[3] + (bottom - padding[3]) * weight).build()
            }
            carTurn = stabilizedCarTurn(camera.bearing, markerBearing, northBlend, compass != null, onRoute)
            val last = lastCamera
            if (last == null || completedFlight || !nearCamera(last, camera)) {
                lastCamera = camera
                outputCamera(camera, synchronize = last == null || completedFlight)
            }
        }
        onRouteAlong?.invoke(if (onRoute) shownAlong else n.progress?.alongMeters)
    }

    private fun outputCamera(camera: CameraPosition, synchronize: Boolean) {
        val output = cameraOutput
        if (output != null) output(camera, synchronize)
        else map?.moveCamera(CameraUpdateFactory.newCameraPosition(camera))
    }

    private fun nearCamera(a: CameraPosition, b: CameraPosition): Boolean {
        val center = a.target ?: return false
        val next = b.target ?: return false
        val pad = a.padding ?: return false
        val other = b.padding ?: return false
        return abs(a.zoom - b.zoom) < 0.001 && abs(a.tilt - b.tilt) < 0.05 &&
            abs((a.bearing - b.bearing + 540) % 360 - 180) < 0.07 &&
            center.kite().distanceTo(next.kite()) < 0.16 &&
            pad.indices.all { abs(pad[it] - other[it]) < 0.4 }
    }

    private fun coord(along: Double): LatLng = Geo.point(line, along, cum)

    private fun roadBearing(along: Double, behind: Double = 5.0, ahead: Double = 15.0): Double {
        val a = Geo.point(line, max(0.0, along - behind), cum)
        val b = Geo.point(line, along + ahead, cum)
        return if (a == b) shownBearing else Geo.bearing(a, b)
    }

    private fun moved(c: LatLng, meters: Double, bearing: Double): LatLng {
        val r = bearing * PI / 180
        val dLat = meters * cos(r) / 111_320
        val dLng = meters * sin(r) / (111_320 * max(0.2, cos(c.lat * PI / 180)))
        return LatLng(c.lat + dLat, c.lng + dLng)
    }
}
