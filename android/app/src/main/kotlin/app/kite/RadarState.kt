package app.kite

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color as AndroidColor
import androidx.compose.runtime.*
import app.kite.core.ChmiNowcast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import app.kite.core.RainRadar
import kotlinx.coroutines.delay

internal object RadarState {
    const val LAYER = "kite-rain-radar"
    var frames by mutableStateOf<List<RainRadar.Frame>>(emptyList())
        private set
    var index by mutableIntStateOf(0)
    var playing by mutableStateOf(false)
    var displayed by mutableStateOf<RainRadar.Frame?>(null)
        internal set
    var unavailable by mutableStateOf(false)
        private set
    var forecastRequested by mutableStateOf(false)
    var forecastLoaded by mutableStateOf(false)
        private set
    var inCentralEurope by mutableStateOf(true)
        private set

    private var rainViewerObserved = emptyList<RainRadar.Frame>()
    private var chmiObservedFrames = emptyList<RainRadar.Frame>()
    private var forecastRun: ChmiNowcast.Archive? = null
    private var observedImages = LinkedHashMap<String, Bitmap>()
    private var forecastImages = emptyMap<RainRadar.Frame, Bitmap>()
    val current get() = frames.getOrNull(index)

    fun noteViewport(lat: Double, lng: Double) {
        val covered = ChmiNowcast.covers(lat, lng)
        if (covered != inCentralEurope) {
            inCentralEurope = covered
            publish()
        }
    }

    fun forecastImage(frame: RainRadar.Frame): Bitmap? {
        if (frame.forecast) return forecastImages[frame]
        if (frame.path.startsWith("chmi:")) return observedImages[frame.path.removePrefix("chmi:")]
        return null
    }

    suspend fun update() {
        while (true) {
            val result = RainRadar.latest()
            unavailable = result.isEmpty() && chmiObservedFrames.isEmpty()
            if (result.isNotEmpty()) rainViewerObserved = result
            publish()
            delay(if (unavailable) 60_000 else 5 * 60_000L)
        }
    }

    suspend fun updateForecast() {
        while (true) {
            val now = System.currentTimeMillis()
            // 1. Fetch ČHMÚ observed 5-min frames (same grid & unified palette as forecast!)
            val obsIndex = ChmiNowcast.latestObservedIndex(now, limit = 13)
            if (obsIndex.isNotEmpty()) {
                val needed = obsIndex.filter { (name, _) -> name !in observedImages }
                if (needed.isNotEmpty()) {
                    val downloaded = coroutineScope {
                        needed.map { (name, t) -> async(Dispatchers.IO) { ChmiNowcast.fetchObserved(name, t) } }.awaitAll()
                    }.filterNotNull()
                    val decoded = withContext(Dispatchers.Default) {
                        downloaded.mapNotNull { snap -> bitmap(snap.png)?.let { snap.name to it } }
                    }
                    decoded.forEach { (name, bmp) -> observedImages[name] = bmp }
                }
                val validNames = obsIndex.mapTo(HashSet()) { it.first }
                observedImages.keys.retainAll(validNames)
                chmiObservedFrames = obsIndex.mapNotNull { (name, t) ->
                    if (name in observedImages) RainRadar.Frame(t, "chmi:$name", forecastRun = null) else null
                }
                unavailable = false
            }

            // 2. Fetch ČHMÚ COTREC forecast archive (+10..+60 min)
            val latest = ChmiNowcast.latest(now)
            if (latest != null && latest != forecastRun) {
                val files = ChmiNowcast.frames(latest)
                val loaded = withContext(Dispatchers.Default) {
                    files.mapNotNull { file ->
                        bitmap(file.png)?.let {
                            RainRadar.Frame(file.validAt, latest.name, latest.issuedAt) to it
                        }
                    }.toMap()
                }
                if (loaded.isNotEmpty()) {
                    forecastRun = latest
                    forecastImages = loaded
                }
            }
            forecastLoaded = true
            publish()
            delay(5 * 60_000L)
        }
    }

    fun latestObserved() {
        index = frames.indexOfLast { !it.forecast }.coerceAtLeast(0)
    }

    fun firstForecast() {
        frames.indexOfFirst { it.forecast }.takeIf { it >= 0 }?.let { index = it }
    }

    private fun publish() {
        val now = System.currentTimeMillis()
        // Unified single-provider timeline in Central Europe: ČHMÚ observed + ČHMÚ forecast (zero provider switch!).
        // Outside Central Europe (or if ČHMÚ observed is unavailable), smoothly fall back to RainViewer global radar.
        val useUnifiedChmi = inCentralEurope && chmiObservedFrames.isNotEmpty()
        val observed = if (useUnifiedChmi) chmiObservedFrames else rainViewerObserved
        val lastObsTime = observed.lastOrNull()?.timestamp ?: now
        val future = if (inCentralEurope) {
            forecastImages.keys.filter { it.timestamp > lastObsTime }.sortedBy { it.timestamp }
        } else emptyList()
        val next = observed + future
        if (next == frames) return
        val previous = current
        val stickToNow = !playing && previous != null && !previous.forecast &&
            previous == frames.lastOrNull { !it.forecast }
        frames = next
        index = when {
            previous?.forecast == true -> next.indexOfFirst { it.forecast && it.timestamp >= previous.timestamp }
                .takeIf { it >= 0 } ?: next.indexOfLast { it.forecast }.takeIf { it >= 0 } ?: next.indexOfLast { !it.forecast }
            stickToNow || previous == null -> next.indexOfLast { !it.forecast }.takeIf { it >= 0 } ?: 0
            else -> next.indexOf(previous).takeIf { it >= 0 } ?: next.indexOfLast { !it.forecast }
        }.coerceAtLeast(0)
    }

    /**
     * Remaps ČHMÚ dBZ palette pixels to a unified smooth meteorological ramp (blue -> cyan -> green -> yellow -> orange -> red -> magenta)
     * and strips neutral black/gray reference map outlines, so observed & forecast frames look 100% consistent.
     */
    private fun remapChmiPixel(argb: Int): Int {
        val a = (argb ushr 24) and 255
        if (a < 16) return 0
        val r = (argb ushr 16) and 255
        val g = (argb ushr 8) and 255
        val b = argb and 255
        // Strip neutral black/gray reference map outlines
        if (kotlin.math.abs(r - g) <= 6 && kotlin.math.abs(g - b) <= 6) return 0
        val hsv = FloatArray(3)
        AndroidColor.RGBToHSV(r, g, b, hsv)
        val hue = hsv[0]
        val v = hsv[2]
        // Map ČHMÚ color scale (purple/dark blue = very light rain -> blue -> cyan -> green -> yellow -> orange -> red -> white/magenta = hail)
        return when {
            // Very light echoes (dark purple / deep indigo in ČHMÚ)
            hue in 248f..300f && v < 0.72f -> 0xB87DD3FC.toInt() // soft sky cyan
            // Light rain (blue -> azure)
            hue in 185f..248f -> 0xD438BDF8.toInt() // clear cyan-blue
            // Light-moderate rain (green)
            hue in 85f..185f -> 0xE622C55E.toInt() // crisp emerald green
            // Moderate rain (yellow)
            hue in 45f..85f -> 0xF0FACC15.toInt() // bright yellow
            // Heavy rain (orange)
            hue in 16f..45f -> 0xF5FB923C.toInt() // vivid orange
            // Downpour (red)
            hue < 16f || hue > 340f -> 0xFAEF4444.toInt() // strong red
            // Severe storm / hail (bright magenta / violet)
            else -> 0xFFD946EF.toInt()
        }
    }

    private fun bitmap(bytes: ByteArray): Bitmap? {
        val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
        val width = source.width
        val height = source.height
        if (width != 680 || height != 460) {
            source.recycle()
            return null
        }
        val pixels = IntArray(width * height)
        source.getPixels(pixels, 0, width, 0, 0, width, height)
        source.recycle()
        for (i in pixels.indices) {
            pixels[i] = remapChmiPixel(pixels[i])
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    suspend fun play() {
        while (playing && frames.size > 1) {
            delay(if (index == frames.lastIndex) 2_200L else 1_100L)
            val count = frames.size
            if (count < 2) return
            index = (index + 1) % count
        }
    }
}
