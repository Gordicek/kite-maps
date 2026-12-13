package app.kite

import android.content.Context
import android.view.MotionEvent
import android.graphics.PointF
import android.view.HapticFeedbackConstants
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import com.mapbox.maps.MapView as StandardMapView
import org.maplibre.android.maps.MapLibreMapOptions
import org.maplibre.android.maps.MapView

/** Keeps touch delivery on the visible map while the Standard renderer loads or falls back. */
class KiteMapSurface(
    context: Context, private val lifecycle: Lifecycle, private val kite: KiteMap, private val scenery: MapboxScenery,
    private val model: AppModel,
) : FrameLayout(context) {
    private val classic = MapView(
        context,
        MapLibreMapOptions.createFromAttributes(context)
            .textureMode(false)
            .crossSourceCollisions(false)
            .camera(kite.startupCamera()),
    )
    private var standard: StandardMapView? = null
    private var activeToken: String? = null
    private var useStandard = false
    private var destroyed = false
    private var requestedLook: MapboxScenery.Look? = null
    private var targetFps = 60
    private var lastFrameRate: MapFrameRate? = null
    private var activityStarted = false
    private var classicRunning = false
    private var cruiseNeedsClassic = false
    private var mapOccluded = false

    private fun updateClassicRendering() {
        val running = activityStarted && (!useStandard || cruiseNeedsClassic)
        if (classicRunning == running) return
        classicRunning = running
        if (running) {
            classic.onStart()
            classic.onResume()
        } else {
            classic.onPause()
            classic.onStop()
        }
    }

    private fun resolveTargetFps(mode: MapFrameRate): Int {
        if (mode == MapFrameRate.FPS_60) return 60
        val rate = display?.refreshRate ?: resources.displayMetrics.let { 60f }
        return kotlin.math.round(rate).toInt().coerceIn(60, 120)
    }

    private fun applyFrameRate(mode: MapFrameRate, force: Boolean = false) {
        val next = resolveTargetFps(mode)
        if (!force && next == targetFps && lastFrameRate == mode) return
        targetFps = next
        lastFrameRate = mode
        val activeFps = if (mapOccluded) 1 else targetFps
        classic.setMaximumFps(if (useStandard) 1 else activeFps)
        scenery.setMaximumFps(activeFps)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        applyFrameRate(AppSettings.mapFrameRate)
    }

    private val startStandard = Runnable {
        val token = activeToken ?: return@Runnable
        val look = requestedLook ?: return@Runnable
        if (destroyed || standard != null) return@Runnable
        try {
            val landBg = runCatching { android.graphics.Color.parseColor(look.palette[MapColor.LAND]) }
                .getOrDefault(if (look.dark) 0xFF141820.toInt() else 0xFFF2F3F5.toInt())
            setBackgroundColor(landBg)
            scenery.setLook(look)
            standard = scenery.attach(context, token, targetFps).also { map ->
                map.setBackgroundColor(landBg)
                map.visibility = INVISIBLE
                addView(map, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
        } catch (e: RuntimeException) {
            Log.w("KiteMapSurface", "Mapbox initialization failed", e)
            scenery.abortAttach()
            standard = null
        }
    }
    private val observer = LifecycleEventObserver { _, event ->
        when (event) {
            Lifecycle.Event.ON_START -> {
                activityStarted = true
                updateClassicRendering()
                model.glide.setSurfaceVisible(true)
                applyRenderer()
            }
            Lifecycle.Event.ON_RESUME -> {
                if (classicRunning) classic.onResume()
                model.glide.setSurfaceVisible(true)
                postOnAnimation {
                    if (!destroyed && !model.glide.mapTouched) model.glide.restoreFollowingCamera()
                }
            }
            Lifecycle.Event.ON_PAUSE -> if (classicRunning) classic.onPause()
            Lifecycle.Event.ON_STOP -> {
                cancelMapTouch()
                model.glide.setSurfaceVisible(false)
                activityStarted = false
                updateClassicRendering()
            }
            Lifecycle.Event.ON_DESTROY -> dispose()
            else -> Unit
        }
    }

    init {
        addView(classic, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        classic.onCreate(null)
        targetFps = resolveTargetFps(AppSettings.mapFrameRate)
        classic.setMaximumFps(targetFps)
        kite.attach(classic)
        lifecycle.addObserver(observer)
    }

    fun show(
        token: String?,
        ready: Boolean,
        look: MapboxScenery.Look,
        frameRate: MapFrameRate,
        cruise: Boolean,
        occluded: Boolean = false,
    ) {
        if (destroyed) return
        requestedLook = look
        cruiseNeedsClassic = cruise
        val occlusionChanged = mapOccluded != occluded
        mapOccluded = occluded
        applyFrameRate(frameRate, force = occlusionChanged)
        if (occlusionChanged) {
            KiteDebugRecorder.record("PERF", if (occluded) "map_throttled_occluded" else "map_resumed_visible", "fps=${if (occluded) 1 else targetFps}")
        }
        if (token != activeToken) {
            removeCallbacks(startStandard)
            removeStandard()
            activeToken = token
            // Start Standard renderer on the next UI frame so MapLibre initializes without a 120ms blank delay.
            if (token != null) post(startStandard)
        }
        standardReady = ready
        applyRenderer()
        updateClassicRendering()
    }

    private var standardReady = false

    private fun applyRenderer() {
        // The AndroidView has already accepted this stream. Finish it on the same SDK.
        if (destroyed || touchTarget != null) return
        val showStandard = standardReady && standard != null
        if (useStandard == showStandard) return
        if (showStandard) model.map?.cameraPosition?.let(scenery::syncFromKite)
        val activeFps = if (mapOccluded) 1 else targetFps
        classic.setMaximumFps(if (showStandard) 1 else activeFps)
        scenery.setMaximumFps(activeFps)
        classic.visibility = if (showStandard) GONE else VISIBLE
        useStandard = showStandard
        updateClassicRendering()
        standard?.visibility = if (showStandard) VISIBLE else INVISIBLE
        kite.rendererShown(showStandard)
        kite.refreshScenery()
        KiteDebugRecorder.record("MAP", "renderer_switched", if (showStandard) "mapbox_standard" else "maplibre")
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != 0 && h != 0) postOnAnimation {
            if (!destroyed) {
                val density = resources.displayMetrics.density
                model.glide.resize(w / density, h / density)
                model.glide.restoreFollowingCamera()
            }
        }
    }

    private data class Hold(val id1: Int, val id2: Int, val p1: PointF, val p2: PointF, val downAt: Long)
    private var hold: Hold? = null
    private var touchTarget: View? = null
    private var touchStartedAt = 0L
    private var singleFinger = false
    private var measured = false
    private var downX = 0f
    private var downY = 0f
    private val touchSlop = android.view.ViewConfiguration.get(context).scaledTouchSlop
    private val finishHold = Runnable {
        val h = hold ?: return@Runnable
        hold = null
        fun at(p: PointF) = if (useStandard) scenery.pointAt(p.x, p.y) else kite.pointAt(p.x, p.y)
        val a = at(h.p1) ?: return@Runnable
        val b = at(h.p2) ?: return@Runnable
        model.mapNavigator?.following = false
        model.browseFollowing = false
        model.measurement = a to b
        measured = true
        val event = MotionEvent.obtain(h.downAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, h.p1.x, h.p1.y, 0)
        try { deliver(event) } finally { event.recycle() }
        performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
    }

    private fun cancelHold() {
        hold = null
        removeCallbacks(finishHold)
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                cancelMapTouch()
                model.placesMenuExpanded = false
                if (model.flyover?.paused == false) model.flyover = model.flyover?.copy(paused = true)
                touchTarget = if (useStandard) standard ?: classic else classic
                touchStartedAt = event.downTime
                singleFinger = true
                measured = false
                downX = event.x
                downY = event.y
                model.glide.mapGestureMoved = false
                model.glide.mapTouched = true
            }
            MotionEvent.ACTION_POINTER_DOWN -> {
                singleFinger = false
                cancelHold()
                if (event.pointerCount == 2 && !measured && !model.placingStop && model.streetView == null) {
                    hold = Hold(event.getPointerId(0), event.getPointerId(1),
                        PointF(event.getX(0), event.getY(0)), PointF(event.getX(1), event.getY(1)), event.downTime)
                    postDelayed(finishHold, 550L)
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = event.x - downX
                val dy = event.y - downY
                if (model.glide.mapTouched && (event.pointerCount > 1 || dx * dx + dy * dy > touchSlop * touchSlop)) {
                    model.glide.mapGestureMoved = true
                }
                hold?.let { h ->
                    fun moved(id: Int, from: PointF): Boolean {
                        val i = event.findPointerIndex(id)
                        val slop = 9f * resources.displayMetrics.density
                        return i < 0 || kotlin.math.abs(event.getX(i) - from.x) > slop || kotlin.math.abs(event.getY(i) - from.y) > slop
                    }
                    if (moved(h.id1, h.p1) || moved(h.id2, h.p2)) cancelHold()
                }
            }
            MotionEvent.ACTION_POINTER_UP -> cancelHold()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                cancelHold()
                model.glide.mapTouched = false
            }
        }
        return try {
            if (touchTarget == null) false else {
                if (!measured) {
                    deliver(event)
                    val dx = event.x - downX
                    val dy = event.y - downY
                    if (event.actionMasked == MotionEvent.ACTION_UP && touchTarget === standard && singleFinger &&
                        !model.glide.mapGestureMoved && event.eventTime - touchStartedAt < ViewConfiguration.getLongPressTimeout() &&
                        dx * dx + dy * dy <= touchSlop * touchSlop) {
                        scenery.tapUp(event.x, event.y)
                    }
                }
                true
            }
        } finally {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                clearMapTouch()
                if (useStandard != (standardReady && standard != null)) postOnAnimation(::applyRenderer)
            }
        }
    }

    private fun deliver(event: MotionEvent) {
        val target = touchTarget ?: return
        if (target === standard) {
            scenery.touch(event)
            target.dispatchTouchEvent(event)
            return
        }
        if (kite.onClassicTouch(event)) {
            if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
                post { kite.onClassicTouchReleased() }
            }
            return
        }
        target.dispatchTouchEvent(event)
        if (event.actionMasked == MotionEvent.ACTION_UP || event.actionMasked == MotionEvent.ACTION_CANCEL) {
            post { kite.onClassicTouchReleased() }
        }
    }

    private fun clearMapTouch() {
        touchTarget = null
        model.glide.mapTouched = false
        model.glide.mapGestureMoved = false
    }

    private fun cancelMapTouch() {
        if (touchTarget == null) return
        cancelHold()
        val event = MotionEvent.obtain(touchStartedAt, SystemClock.uptimeMillis(), MotionEvent.ACTION_CANCEL, downX, downY, 0)
        try {
            if (!measured) deliver(event)
        } finally {
            event.recycle()
            clearMapTouch()
        }
    }

    private fun removeStandard() {
        val map = standard ?: return
        if (touchTarget === map) cancelMapTouch()
        if (useStandard && !destroyed) {
            val camera = model.glide.followingCamera ?: scenery.cameraPosition()
            camera?.let { kite.syncFromScenery(it, force = true) }
        }
        scenery.detach(map)
        removeView(map)
        map.onDestroy()
        standard = null
    }

    fun dispose() {
        if (destroyed) return
        destroyed = true
        cancelMapTouch()
        lifecycle.removeObserver(observer)
        removeCallbacks(startStandard)
        activityStarted = false
        updateClassicRendering()
        kite.detach(classic)
        removeStandard()
        classic.onDestroy()
    }
}
