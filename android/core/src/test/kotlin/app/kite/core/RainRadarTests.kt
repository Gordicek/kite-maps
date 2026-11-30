package app.kite.core

import kotlin.test.*

class RainRadarTests {
    @Test fun keepsOnlyTrustedPastFramesInChronologicalOrder() {
        val fixture = """{
          "host": "https://tilecache.rainviewer.com",
          "radar": {
            "past": [
              {"time": 3200, "path": "/v2/radar/321e64c83434"},
              {"time": 2600, "path": "/v2/radar/2600"},
              {"time": 2600, "path": "/v2/radar/2601"},
              {"time": 2800, "path": "//example.com/not-a-tile"}
            ],
            "nowcast": [{"time": 3800, "path": "/v2/radar/3800"}]
          }
        }"""
        val frames = RainRadar.parse(fixture.encodeToByteArray())
        assertEquals(listOf(2600000L, 3200000L), frames.map { it.timestamp })
        assertEquals("https://tilecache.rainviewer.com/v2/radar/321e64c83434/512/{z}/{x}/{y}/2/1_1.png", frames.last().template)
        assertTrue(RainRadar.parse(fixture.replace("tilecache.rainviewer.com", "example.com").encodeToByteArray()).isEmpty())
    }
}
