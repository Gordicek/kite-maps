package app.kite

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.runtime.*
import app.kite.core.ChmiNowcast
import kotlinx.coroutines.Dispatchers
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
    private var observed = emptyList<RainRadar.Frame>()
    private var forecastRun: ChmiNowcast.Archive? = null
    private var images = emptyMap<RainRadar.Frame, Bitmap>()
    val current get() = frames.getOrNull(index)

    fun forecastImage(frame: RainRadar.Frame): Bitmap? = images[frame]

    suspend fun update() {
        while (true) {
            val result = RainRadar.latest()
            unavailable = result.isEmpty()
            if (result.isNotEmpty()) observed = result
            publish()
            delay(if (unavailable) 60_000 else 5 * 60_000L)
        }
    }

    suspend fun updateForecast() {
        while (true) {
            val now = System.currentTimeMillis()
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
                    images = loaded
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
        val next = observed + images.keys.filter { it.timestamp > now }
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
        // Black and gray outlines belong to the supplied reference map, not the radar echoes.
        for (i in pixels.indices) {
            val rgb = pixels[i]
            val red = rgb shr 16 and 255
            if (red == (rgb shr 8 and 255) && red == (rgb and 255)) pixels[i] = 0
        }
        return Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888)
    }

    suspend fun play() {
        while (playing && frames.size > 1) {
            delay(if (index == frames.lastIndex) 2_200L else 1_200L)
            val count = frames.size
            if (count < 2) return
            index = (index + 1) % count
        }
    }
}
