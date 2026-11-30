package app.kite

import app.kite.core.RainRadar
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.Test

class RadarLayersTests {
    @Test fun replacementDoesNotRemoveTheVisibleFrameBeforeNewTilesAreReady() {
        val scope = CoroutineScope(Dispatchers.Unconfined)
        val fake = object : RadarLayers.Renderer {
            override val style = Any()
            val active = mutableMapOf<String, Double>()
            override fun add(id: String, frame: RainRadar.Frame, opacity: Double) { active[id] = opacity }
            override fun opacity(id: String, value: Double) { active[id] = value }
            override fun remove(id: String) { active.remove(id) }
        }
        try {
            val first = RainRadar.Frame(100L, "/v2/radar/abcd")
            val second = RainRadar.Frame(200L, "/v2/radar/ef56")
            val layers = RadarLayers(scope)
            layers.update(first, 0.68, fake)
            val old = fake.active.keys.single()
            layers.update(second, 0.68, fake)
            assertEquals(2, fake.active.size)
            assertEquals(first, RadarState.displayed)
            val next = fake.active.keys.first { it != old }
            assertEquals(0.001, fake.active[next])
            layers.loaded(next)
            assertFalse(old in fake.active)
            assertEquals(0.68, fake.active[next])
            assertEquals(second, RadarState.displayed)
            layers.update(null, 0.68, fake)
            assertTrue(fake.active.isEmpty())
        } finally {
            RadarState.displayed = null
            scope.cancel()
        }
    }
}
