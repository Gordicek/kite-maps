package app.kite.core

import kotlin.math.max
import kotlin.math.min

/**
 * How far out the driving map sits and how much it tilts, from your speed and the next turn.
 * On a long stretch it pulls back and tilts up so you see far ahead; well ahead of a turn it
 * glides in smoothly with a C2 quintic curve and flattens so the whole junction and the road you
 * turn onto fill the screen; after the turn it eases gently back out.
 */
object NavZoom {
    /** Meters across the screen, and the camera's tilt in degrees. */
    data class View(val across: Double, val pitch: Double)

    /** Minimum distance before a turn where zoom starts closing in, and where it is fully in. */
    const val NEAR_START = 560.0
    const val NEAR_END = 75.0

    /** Speed-aware approach distance: starts smoothly zooming in earlier when moving faster. */
    fun turnApproachStart(speed: Double): Double =
        min(840.0, max(NEAR_START, 480.0 + max(0.0, speed) * 12.0))

    /** The view for driving at [speed] m/s with the next maneuver [toNext] meters away, or a fixed close view on foot or by bike. */
    fun view(speed: Double, toNext: Double?, next: ManeuverType?, driving: Boolean): View {
        if (!driving) return View(265.0, 50.0)
        val v = max(0.0, speed)
        var across = min(1280.0, max(400.0, 275.0 + v * 28.0))
        var pitch = 50.0
        if (toNext != null && next != null) {
            val d = toNext
            val turning = next != ManeuverType.STRAIGHT && next != ManeuverType.ARRIVE &&
                next != ManeuverType.DEPART && next != ManeuverType.UNKNOWN
            val nearStart = turnApproachStart(v)
            if (turning && d < nearStart) {
                // C2 quintic smootherstep from nearStart down to NEAR_END: zero jerk entering and leaving the turn glide.
                val t = ((d - NEAR_END) / (nearStart - NEAR_END)).coerceIn(0.0, 1.0)
                val f = t * t * t * (t * (t * 6.0 - 15.0) + 10.0)
                val close = max(if (next == ManeuverType.ROUNDABOUT) 230.0 else 190.0, v * 9.2)
                if (close < across) across = close + (across - close) * f
                pitch = 35.0 + 15.0 * f
            } else {
                // A long way to the next turn: pull back smoothly and look further ahead.
                val t = max(0.0, min(1.0, (d - 750.0) / 900.0))
                val f = t * t * (3.0 - 2.0 * t)
                across = min(1620.0, across * (1.0 + 0.22 * f))
                pitch = 50.0 + 5.0 * f
            }
        }
        return View(across, pitch)
    }

    /** How far ahead the next lower limit shows: about 15 seconds at your speed, 200 to 600 m. */
    fun limitHeadsUp(speed: Double): Double = min(600.0, max(200.0, max(0.0, speed) * 15))
}

/** How close the driving map sits, picked in Settings. */
enum class MapZoom(val title: String, val scale: Double) {
    CLOSEST("Very close", 0.50),
    CLOSER("Closer", 0.62),
    NORMAL("Normal", 0.78),
    WIDER("Wider", 1.25);

    companion object {
        fun of(name: String?): MapZoom = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: NORMAL
    }
}

/** Which way the map looks: tilted toward the road ahead, flat facing ahead, or flat with north up. */
enum class MapLook(val title: String, val detail: String) {
    TILTED("3D view", "Tilted toward the road ahead"),
    FLAT("2D view", "Flat, facing the way you go"),
    NORTH("North up", "Flat, with north at the top");

    /** The next one for the map button: 3D, then 2D, then north up, then round again. */
    val next: MapLook get() = when (this) { TILTED -> FLAT; FLAT -> NORTH; NORTH -> TILTED }

    companion object {
        fun of(name: String?): MapLook = entries.firstOrNull { it.name.equals(name, ignoreCase = true) } ?: TILTED
    }
}

/** This view with the zoom setting and the map button's choice applied. */
fun NavZoom.View.applying(zoom: MapZoom, look: MapLook): NavZoom.View =
    NavZoom.View(across * zoom.scale, if (look == MapLook.TILTED) pitch else 0.0)
