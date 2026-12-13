package app.kite

import app.kite.core.RainRadar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** Keep the last frame in view while the new raster source fetches tiles for the viewport. */
internal class RadarLayers(private val scope: CoroutineScope) {
    interface Renderer {
        val style: Any
        fun add(id: String, frame: RainRadar.Frame, opacity: Double)
        fun opacity(id: String, value: Double)
        fun remove(id: String)
    }

    private data class Layer(val id: String, val frame: RainRadar.Frame)
    private var renderer: Renderer? = null
    private var current: Layer? = null
    private var pending: Layer? = null
    private var timeout: Job? = null
    private var sequence = 0L
    private var alpha = 0.0

    fun update(frame: RainRadar.Frame?, opacity: Double, target: Renderer) {
        if (renderer?.style !== target.style) reset()
        renderer = target
        if (frame == null) {
            pending?.let { target.remove(it.id) }
            current?.let { target.remove(it.id) }
            reset()
            return
        }
        alpha = opacity
        current?.let { target.opacity(it.id, alpha) }
        if (pending?.frame != frame) {
            pending?.let { target.remove(it.id) }
            pending = null
            timeout?.cancel()
        }
        if (current?.frame == frame) {
            RadarState.displayed = frame
            return
        }
        if (pending != null) return
        val layer = Layer("${RadarState.LAYER}-${++sequence}", frame)
        if (current == null) {
            target.add(layer.id, frame, alpha)
            current = layer
            RadarState.displayed = frame
        } else {
            // A non-zero opacity lets the renderer prepare the source while the old frame is visible.
            pending = layer
            try {
                target.add(layer.id, frame, 0.001)
            } catch (e: Exception) {
                pending = null
                throw e
            }
            timeout = scope.launch {
                delay(if (frame.chmiImage) 100 else 1_850)
                loaded(layer.id)
            }
        }
    }

    fun loaded(id: String? = pending?.id) {
        val stage = pending?.takeIf { it.id == id } ?: return
        val target = renderer ?: return
        val previous = current
        pending = null
        timeout?.cancel()
        timeout = null
        runCatching {
            target.opacity(stage.id, alpha)
            previous?.let { target.remove(it.id) }
            current = stage
            RadarState.displayed = stage.frame
        }.onFailure { android.util.Log.w("KiteRadar", "Could not switch radar frame", it) }
    }

    fun reset() {
        timeout?.cancel()
        timeout = null
        renderer = null
        current = null
        pending = null
    }
}
