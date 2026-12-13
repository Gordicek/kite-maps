package app.kite

import android.graphics.PointF
import android.view.Choreographer
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.widget.Scroller
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Unified smooth zoom & fling gestures for MapLibre, ported from Vela Maps.
 * Replaces MapLibre's abrupt built-in fling and sticky pinch-to-zoom with an
 * Android [Scroller] + [Choreographer] physics loop that eases pan and zoom
 * inertia together on a single deceleration curve.
 */
internal class MapZoomGestures(
    private val map: MapLibreMap,
    private val view: View,
    private val listener: Listener,
) {
    interface Listener {
        fun onZoomBegin()
        fun onZoom()
        fun onZoomEnd()
        fun following(): Boolean
        fun onSettle()
    }

    private enum class Mode { IDLE, PINCH, QUICK, SETTLE }

    private var mode = Mode.IDLE
    private val gestures = map.gesturesManager
    private val density = view.resources.displayMetrics.density
    private val touchSlop = ViewConfiguration.get(view.context).scaledTouchSlop.toFloat()
    private val doubleTapSlop = ViewConfiguration.get(view.context).scaledDoubleTapSlop.toFloat()

    private var tapUpMs = Long.MIN_VALUE / 2
    private var tapX = 0f
    private var tapY = 0f
    private var downMs = 0L
    private var downX = 0f
    private var downY = 0f
    private var tapping = false
    private var quickArmed = false
    private var lastY = 0f
    private var owned = false

    private var startSpan = 0f
    private var startFocalY = 0f
    private var lastSpan = 0f
    private val focal = PointF()

    private var quickPxPerLevel = 1f
    private var quickDeadPx = 0f

    private var target = 0.0
    private var framePosted = false
    private val frame = Choreographer.FrameCallback { step() }

    private val velocity = VelocityTracker.obtain()
    private val driver = Scroller(view.context, null, false)
    private val flingPxPerLevel = FLING_LEVEL_OF_SCREEN * view.resources.displayMetrics.heightPixels.coerceAtLeast(1)
    private var flinging = false
    private var lastFraction = 0f
    private var flingPanX = 0f
    private var flingPanY = 0f
    private var flingZoom = 0.0
    private var zoomActive = false
    private var pinchFling = 0.0

    private var panned = false
    private var pinched = false
    private var turned = false
    private var tilted = false
    private var liftMs = 0L
    private var snapVx = 0f
    private var snapVy = 0f
    private var hasSnap = false

    val isActive: Boolean get() = mode != Mode.IDLE || flinging

    init {
        runCatching {
            gestures.standardScaleGestureDetector.isEnabled = false
            map.uiSettings.isFlingVelocityAnimationEnabled = false
            map.uiSettings.isScaleVelocityAnimationEnabled = false
        }
    }

    fun release() {
        stopFrames()
        velocity.recycle()
        mode = Mode.IDLE
        runCatching {
            gestures.standardScaleGestureDetector.isEnabled = true
            map.uiSettings.isFlingVelocityAnimationEnabled = true
            map.uiSettings.isScaleVelocityAnimationEnabled = true
            gestures.rotateGestureDetector.isEnabled = true
            gestures.shoveGestureDetector.isEnabled = true
            gestures.multiFingerTapGestureDetector.isEnabled = true
        }
    }

    /** True when the event is consumed by this controller and MapLibre must not see it. */
    fun onTouch(ev: MotionEvent): Boolean {
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            velocity.clear()
            pinchFling = 0.0
        }
        velocity.addMovement(ev)
        when (ev.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (mode == Mode.SETTLE) end()
                runCatching {
                    gestures.shoveGestureDetector.isEnabled = true
                    gestures.multiFingerTapGestureDetector.isEnabled = true
                }
                owned = false
                panned = false; pinched = false; turned = false; tilted = false
                liftMs = 0L; hasSnap = false
                downMs = ev.eventTime; downX = ev.x; downY = ev.y
                tapping = true
                quickArmed = zoomAllowed() &&
                    ev.eventTime - tapUpMs <= ViewConfiguration.getDoubleTapTimeout() &&
                    hypot(ev.x - tapX, ev.y - tapY) <= doubleTapSlop
                if (quickArmed) quickDeadPx = (QUICK_DEAD_DP * density).roundToInt().toFloat()
                return false
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                tapping = false
                quickArmed = false
                if (owned) {
                    if (mode == Mode.QUICK) lift()
                    return true
                }
                liftMs = 0L
                if (mode == Mode.SETTLE) end()
                if (mode == Mode.PINCH) lastSpan = span(ev, -1)
                else rebase(span(ev, -1))
                return false
            }
            MotionEvent.ACTION_MOVE -> {
                if (tapping && hypot(ev.x - downX, ev.y - downY) > touchSlop) tapping = false
                if (!owned) {
                    if (gestures.moveGestureDetector.isInProgress) panned = true
                    if (gestures.rotateGestureDetector.isInProgress) turned = true
                    if (gestures.shoveGestureDetector.isInProgress) tilted = true
                }
                when {
                    owned -> if (mode == Mode.QUICK) quickMove(ev)
                    ev.pointerCount >= 2 -> pinchMove(ev)
                    quickArmed && abs(ev.y - downY).roundToInt() > maxOf(touchSlop, quickDeadPx) -> startQuick(ev)
                }
                return owned
            }
            MotionEvent.ACTION_POINTER_UP -> {
                if (owned) return true
                liftMs = ev.eventTime
                averageVelocity(ev).let { (vx, vy) -> snapVx = vx; snapVy = vy; hasSnap = true }
                if (ev.pointerCount - 1 >= 2) {
                    if (mode == Mode.PINCH) lastSpan = span(ev, ev.actionIndex) else rebase(span(ev, ev.actionIndex))
                } else if (mode == Mode.PINCH) {
                    pinchFling = pinchSpeed(ev)
                    lift()
                }
                return false
            }
            MotionEvent.ACTION_UP -> {
                val took = owned
                owned = false
                if (!took && gestures.moveGestureDetector.isInProgress) panned = true
                var zoomSpeed = pinchFling
                if (mode == Mode.QUICK) {
                    velocity.computeCurrentVelocity(1000)
                    zoomSpeed = QUICK_LEVELS_PER_HEIGHT * velocity.getYVelocity(ev.getPointerId(0)) / view.height.coerceAtLeast(1)
                    focal.set(view.width / 2f, view.height / 2f)
                }
                val (panVx, panVy) = if (!took && panned && !tilted && map.uiSettings.isScrollGesturesEnabled &&
                    !((pinched || turned) && listener.following())
                ) {
                    if (hasSnap && ev.eventTime <= liftMs + LIFT_SNAPSHOT_MS) snapVx to snapVy else averageVelocity(ev)
                } else 0f to 0f
                if (mode == Mode.QUICK || mode == Mode.PINCH) lift()
                fling(panVx, panVy, zoomSpeed)
                pinchFling = 0.0
                tapUpMs = if (tapping && !quickArmed && !took &&
                    ev.eventTime - downMs < ViewConfiguration.getLongPressTimeout()
                ) ev.eventTime else Long.MIN_VALUE / 2
                tapX = ev.x; tapY = ev.y
                tapping = false
                quickArmed = false
                return took
            }
            MotionEvent.ACTION_CANCEL -> {
                val took = owned
                owned = false
                if (mode == Mode.QUICK || mode == Mode.PINCH) lift()
                pinchFling = 0.0
                tapUpMs = Long.MIN_VALUE / 2
                tapping = false
                quickArmed = false
                return took
            }
        }
        return owned
    }

    private fun zoomAllowed() = map.uiSettings.isZoomGesturesEnabled

    private fun pinchMove(ev: MotionEvent) {
        if (mode == Mode.QUICK) return
        val s = span(ev, -1)
        if (mode != Mode.PINCH) {
            if (startSpan <= 0f || abs(s - startSpan) < pinchStartPx()) return
            if (map.uiSettings.isTiltGesturesEnabled && abs(s - startSpan) < TILT_GUARD * abs(focal.y - startFocalY)) return
            if (!zoomAllowed() || gestures.shoveGestureDetector.isInProgress) return
            begin(Mode.PINCH)
            pinched = true
            lastSpan = startSpan
        }
        if (s <= 0f || lastSpan <= 0f) return
        val r = s / lastSpan
        if (r > PINCH_SKIP_LOW && r < PINCH_SKIP_HIGH) return
        zoomBy(ln(r.toDouble()) / LN2)
        lastSpan = s
    }

    private fun pinchStartPx(): Float {
        val dm = view.resources.displayMetrics
        return PINCH_START_INCH * (dm.xdpi + dm.ydpi) / 2f * if (gestures.rotateGestureDetector.isInProgress) 1.15f else 1f
    }

    private fun rebase(s: Float) {
        startSpan = s
        lastSpan = s
        startFocalY = focal.y
    }

    private fun startQuick(ev: MotionEvent) {
        owned = true
        val cancel = MotionEvent.obtain(ev)
        cancel.action = MotionEvent.ACTION_CANCEL
        view.onTouchEvent(cancel)
        cancel.recycle()
        focal.set(view.width / 2f, view.height / 2f)
        lastY = ev.y
        begin(Mode.QUICK)
    }

    private fun quickMove(ev: MotionEvent) {
        zoomBy(((ev.y - lastY) / quickPxPerLevel).toDouble())
        lastY = ev.y
    }

    private fun begin(m: Mode) {
        mode = m
        quickPxPerLevel = (view.height / QUICK_LEVELS_PER_HEIGHT.toFloat()).coerceAtLeast(1f)
        runCatching {
            gestures.shoveGestureDetector.isEnabled = false
            gestures.multiFingerTapGestureDetector.isEnabled = false
            if (m == Mode.PINCH && map.uiSettings.isDisableRotateWhenScaling &&
                !gestures.rotateGestureDetector.isInProgress
            ) gestures.rotateGestureDetector.isEnabled = false
        }
        if (!gestures.moveGestureDetector.isInProgress) map.cancelTransitions()
        target = map.cameraPosition.zoom
        zoomActive = true
        listener.onZoomBegin()
    }

    private fun zoomBy(levels: Double) {
        if (levels == 0.0 || levels.isNaN()) return
        target = (target + levels).coerceIn(map.minZoomLevel, map.maxZoomLevel)
        postFrame()
    }

    private fun lift() {
        mode = Mode.SETTLE
        postFrame()
    }

    private fun averageVelocity(ev: MotionEvent): Pair<Float, Float> {
        velocity.computeCurrentVelocity(1000)
        var vx = 0f
        var vy = 0f
        val n = ev.pointerCount.coerceAtLeast(1)
        for (i in 0 until ev.pointerCount) {
            val id = ev.getPointerId(i)
            vx += velocity.getXVelocity(id)
            vy += velocity.getYVelocity(id)
        }
        return vx / n to vy / n
    }

    private fun pinchSpeed(ev: MotionEvent): Double {
        if (ev.pointerCount < 2) return 0.0
        velocity.computeCurrentVelocity(1)
        val a = ev.getPointerId(0)
        val b = ev.getPointerId(1)
        val s0 = hypot(ev.getX(1) - ev.getX(0), ev.getY(1) - ev.getY(0))
        val s1 = hypot(
            (ev.getX(1) + velocity.getXVelocity(b)) - (ev.getX(0) + velocity.getXVelocity(a)),
            (ev.getY(1) + velocity.getYVelocity(b)) - (ev.getY(0) + velocity.getYVelocity(a)),
        )
        return if (s0 > 0f && s1 > 0f) ln((s1 / s0).toDouble()) / LN2 * 1000.0 else 0.0
    }

    private fun flingDistance(v: Int, min: Int, max: Int): Int =
        Scroller(view.context, null, false).run { fling(0, 0, v, 0, min, max, 0, 0); finalX }

    private fun fling(panVx: Float, panVy: Float, zoomSpeed: Double) {
        var vx = panVx
        var vy = panVy
        var vz = zoomSpeed
        if (abs(vz) > FLING_MAX_LEVELS_PER_S) {
            val k = FLING_MAX_LEVELS_PER_S / abs(vz)
            vx *= k.toFloat(); vy *= k.toFloat(); vz *= k
        }
        val panSpeed = hypot(vx, vy).roundToInt()
        val zoomPx = (vz * flingPxPerLevel).roundToInt()
        if (panSpeed == 0 && zoomPx == 0) return
        val zoomMax = (FLING_MAX_LEVELS * flingPxPerLevel).toInt()
        val panTravel = if (panSpeed == 0) 0 else flingDistance(panSpeed, Int.MIN_VALUE, Int.MAX_VALUE)
        flingPanX = if (panSpeed == 0) 0f else panTravel * vx / panSpeed
        flingPanY = if (panSpeed == 0) 0f else panTravel * vy / panSpeed
        flingZoom = if (zoomPx == 0) 0.0 else flingDistance(zoomPx, -zoomMax, zoomMax) / flingPxPerLevel.toDouble()
        if (mode == Mode.IDLE) target = map.cameraPosition.zoom
        if (flingZoom != 0.0 && !zoomActive) {
            zoomActive = true
            listener.onZoomBegin()
        }
        mode = Mode.SETTLE
        driver.forceFinished(true)
        if (panSpeed >= abs(zoomPx)) driver.fling(0, 0, panSpeed, 0, Int.MIN_VALUE, Int.MAX_VALUE, 0, 0)
        else driver.fling(0, 0, abs(zoomPx), 0, 0, zoomMax, 0, 0)
        lastFraction = 0f
        flinging = true
        postFrame()
    }

    private fun postFrame() {
        if (framePosted) return
        framePosted = true
        Choreographer.getInstance().postFrameCallback(frame)
    }

    private fun stopFrames() {
        if (flinging) {
            driver.forceFinished(true)
            flinging = false
        }
        Choreographer.getInstance().removeFrameCallback(frame)
        framePosted = false
    }

    private fun step() {
        framePosted = false
        if (mode == Mode.IDLE) return
        if (flinging) {
            if (driver.computeScrollOffset()) {
                val fraction = if (driver.finalX == 0) 1f else driver.currX.toFloat() / driver.finalX
                val d = fraction - lastFraction
                lastFraction = fraction
                if (flingPanX != 0f || flingPanY != 0f) map.scrollBy(flingPanX * d, flingPanY * d)
                if (flingZoom != 0.0) target = (target + flingZoom * d).coerceIn(map.minZoomLevel, map.maxZoomLevel)
            } else flinging = false
        }
        val z = map.cameraPosition.zoom
        val a = target - z
        if (abs(a) > SETTLED_LEVELS) {
            val move = when {
                mode == Mode.PINCH || mode == Mode.QUICK || flinging || abs(a) <= SNAP_LEVELS -> a
                a < 0 -> maxOf(a, -DRAIN_GAIN * a * a)
                else -> minOf(a, DRAIN_GAIN * a * a)
            }
            map.setZoom(z + move, focal, 0)
            listener.onZoom()
        }
        when {
            flinging || abs(a) > SETTLED_LEVELS -> postFrame()
            mode == Mode.SETTLE -> end()
        }
    }

    private fun end() {
        stopFrames()
        mode = Mode.IDLE
        runCatching { gestures.rotateGestureDetector.isEnabled = true }
        if (zoomActive) {
            zoomActive = false
            listener.onZoomEnd()
        }
        listener.onSettle()
        runCatching { map.moveCamera(CameraUpdateFactory.zoomBy(SETTLE_ZOOM)) }
    }

    private fun span(ev: MotionEvent, skip: Int): Float {
        var sx = 0f
        var sy = 0f
        var n = 0
        for (i in 0 until ev.pointerCount) if (i != skip) {
            sx += ev.getX(i)
            sy += ev.getY(i)
            n++
        }
        if (n < 2) return 0f
        val fx = sx / n
        val fy = sy / n
        var d = 0f
        for (i in 0 until ev.pointerCount) if (i != skip) d += hypot(ev.getX(i) - fx, ev.getY(i) - fy)
        focal.set(fx, fy)
        return 2f * d / n
    }

    private companion object {
        val LN2 = ln(2.0)
        const val PINCH_START_INCH = 0.045f
        const val PINCH_SKIP_LOW = 0.999f
        const val PINCH_SKIP_HIGH = 1.001001f
        const val QUICK_LEVELS_PER_HEIGHT = 4.0
        const val QUICK_DEAD_DP = 20f
        const val DRAIN_GAIN = 10.0
        const val SNAP_LEVELS = 0.002
        const val SETTLED_LEVELS = 0.0005
        const val FLING_LEVEL_OF_SCREEN = 0.125f
        const val FLING_MAX_LEVELS_PER_S = 15.0
        const val FLING_MAX_LEVELS = 4
        const val LIFT_SNAPSHOT_MS = 100L
        const val TILT_GUARD = 0.5f
        const val SETTLE_ZOOM = 1e-6
    }
}
