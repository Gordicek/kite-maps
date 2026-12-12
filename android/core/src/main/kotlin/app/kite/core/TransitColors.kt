package app.kite.core

import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * Publit-inspired transit colour system with WCAG 2 relative-luminance contrast lifting.
 *
 * Ensures transit line strokes stay legible (contrast >= 1.8) and stop/vehicle badges pop cleanly
 * (contrast >= 2.4) against both light and dark map surfaces.
 */
object TransitColors {
    const val MINIMUM_LINE_CONTRAST = 1.8
    const val MINIMUM_SYMBOL_CONTRAST = 2.4
    const val MINIMUM_OPERATOR_TEXT_CONTRAST = 4.5

    data class RGB(val r: Double, val g: Double, val b: Double) {
        val luminance: Double
            get() {
                fun lin(c: Double) = if (c <= 0.03928) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)
                return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b)
            }

        val hex: String
            get() {
                fun byte(v: Double) = max(0, min(255, Math.round(v * 255.0).toInt()))
                return String.format(Locale.ROOT, "#%02X%02X%02X", byte(r), byte(g), byte(b))
            }

        val rgbInt: Int
            get() {
                fun byte(v: Double) = max(0, min(255, Math.round(v * 255.0).toInt()))
                return (0xFF shl 24) or (byte(r) shl 16) or (byte(g) shl 8) or byte(b)
            }

        companion object {
            fun parse(hex: String?): RGB? {
                var s = hex?.trim() ?: return null
                if (s.startsWith("#")) s = s.drop(1)
                if (s.length == 8) s = s.substring(2)
                if (s.length != 6) return null
                val v = s.toLongOrNull(16) ?: return null
                return RGB(((v shr 16) and 0xFF) / 255.0, ((v shr 8) and 0xFF) / 255.0, (v and 0xFF) / 255.0)
            }

            fun fromInt(argb: Int): RGB =
                RGB(((argb shr 16) and 0xFF) / 255.0, ((argb shr 8) and 0xFF) / 255.0, (argb and 0xFF) / 255.0)
        }
    }

    val darkSurface = RGB.parse("#1C1C1E")!!
    val lightSurface = RGB.parse("#FFFFFF")!!
    private val white = RGB(1.0, 1.0, 1.0)
    private val black = RGB(0.0, 0.0, 0.0)

    fun contrast(a: RGB, b: RGB): Double {
        val l1 = max(a.luminance, b.luminance)
        val l2 = min(a.luminance, b.luminance)
        return (l1 + 0.05) / (l2 + 0.05)
    }

    /** Stable visual mode key that distinguishes Cable/Funicular from Tram alongside all 7 transit modes. */
    fun modeKey(mode: String?, vehicle: TransitLeg.Vehicle): String {
        val raw = mode?.trim()?.uppercase().orEmpty()
        return when {
            raw in setOf("FUNICULAR", "AERIAL_LIFT", "AREAL_LIFT", "CABLE_CAR", "CABLE", "GONDOLA") -> "CABLE"
            "LANOV" in raw || "CABLE" in raw || "FUNICULAR" in raw -> "CABLE"
            else -> vehicle.name
        }
    }

    fun isCable(mode: String?, category: String? = null): Boolean {
        val m = mode?.trim()?.uppercase().orEmpty()
        if (m in setOf("FUNICULAR", "AERIAL_LIFT", "AREAL_LIFT", "CABLE_CAR", "CABLE", "GONDOLA")) return true
        val c = category?.lowercase().orEmpty()
        return "cable" in c || "funicular" in c || "aerial" in c || "lanov" in c || "gondola" in c
    }

    /** Distinct base colour per transit mode (light mode reference). */
    fun baseModeHex(mode: String?, vehicle: TransitLeg.Vehicle): String = when (modeKey(mode, vehicle)) {
        "TRAIN" -> "#EA580C"
        "METRO" -> "#0D9488"
        "TRAM" -> "#DC2626"
        "BUS" -> "#2563EB"
        "TROLLEYBUS" -> "#16A34A"
        "FERRY" -> "#0284C7"
        "CABLE" -> "#9333EA"
        else -> "#475569"
    }

    /** Lifts [hex] towards white on dark maps or towards black on light maps until contrast >= [minContrast]. */
    fun liftContrastHex(hex: String, dark: Boolean, minContrast: Double): String {
        val c = RGB.parse(hex) ?: return if (hex.startsWith("#")) hex.uppercase(Locale.ROOT) else "#${hex.uppercase(Locale.ROOT)}"
        val surface = if (dark) darkSurface else lightSurface
        if (contrast(c, surface) >= minContrast) return c.hex
        val target = if (dark) white else black
        for (step in 1..24) {
            val a = step / 24.0
            val m = RGB(c.r + (target.r - c.r) * a, c.g + (target.g - c.g) * a, c.b + (target.b - c.b) * a)
            if (contrast(m, surface) >= minContrast) return m.hex
        }
        return target.hex
    }

    /** Map route/network line colour with WCAG >= 1.8 contrast against the active map surface. */
    fun strokeHex(hex: String, dark: Boolean): String =
        liftContrastHex(hex, dark, MINIMUM_LINE_CONTRAST)

    /** Stop / live-vehicle badge colour with WCAG >= 2.4 contrast against dark map surfaces. */
    fun symbolHex(mode: String?, vehicle: TransitLeg.Vehicle, dark: Boolean): String {
        val base = baseModeHex(mode, vehicle)
        return if (!dark) base else liftContrastHex(base, dark = true, minContrast = MINIMUM_SYMBOL_CONTRAST)
    }

    fun symbolColorInt(mode: String?, vehicle: TransitLeg.Vehicle, dark: Boolean): Int =
        RGB.parse(symbolHex(mode, vehicle, dark))?.rgbInt ?: 0xFF475569.toInt()

    fun strokeColorInt(hex: String, dark: Boolean): Int =
        RGB.parse(strokeHex(hex, dark))?.rgbInt ?: 0xFF2563EB.toInt()

    /** Legible badge text colour (#FFFFFF or #0F172A) for any given badge fill hex. */
    fun badgeTextColorInt(bgHex: String): Int {
        val bg = RGB.parse(bgHex) ?: return 0xFFFFFFFF.toInt()
        return if (contrast(white, bg) >= contrast(black, bg)) 0xFFFFFFFF.toInt() else 0xFF0F172A.toInt()
    }

    /** Legible badge text colour (#FFFFFF or #0F172A) for any ARGB badge fill int. */
    fun badgeTextColorInt(argb: Int): Int {
        val bg = RGB(((argb shr 16) and 0xFF) / 255.0, ((argb shr 8) and 0xFF) / 255.0, (argb and 0xFF) / 255.0)
        return if (contrast(white, bg) >= contrast(black, bg)) 0xFFFFFFFF.toInt() else 0xFF0F172A.toInt()
    }
}
