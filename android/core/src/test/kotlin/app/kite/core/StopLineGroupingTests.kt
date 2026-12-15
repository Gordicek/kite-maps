package app.kite.core

import kotlin.test.Test
import kotlin.test.assertEquals

class StopLineGroupingTests {
    private fun row(line: String, mode: String, headsign: String, minutes: Long, routeId: String? = null) = Transitous.Departure(
        line, mode, null, null, headsign, 1_000_000L + minutes * 60_000L, null, routeId = routeId)

    @Test fun everyLineOnceInsideItsModeWithItsDirections() {
        val rows = listOf(
            row("20", "BUS", "Chomoutov, škola", 2, "r20"), row("13", "BUS", "Hlavní nádraží", 10, "r13"),
            row("1", "TRAM", "Fibichova", 8, "r1a"), row("1", "TRAM", "Nová Ulice", 8, "r1a"),
            row("1", "TRAM", "Fibichova", 23, "r1a"), row("5", "TRAM", "Fibichova", 12), row("5", "TRAM", "U Kapličky", 27),
            row("1", "TRAM", "Fibichova", 38), row("7", "TRAM", "Fibichova", 0), row("7", "TRAM", "Něředín, krematorium", 0),
            row("22", "BUS", "Šlechtitelů", 20), row("R", "TRAIN", "Praha", 35), row("AEx", "BUS", "Olomouc", 3),
        )
        val lines = StopLineGrouping.group(rows)
        assertEquals(listOf("R", "1", "5", "7", "13", "20", "22", "AEx"), lines.map { it.first.line })
        assertEquals(listOf("TRAM", "TRAM", "TRAM"), lines.drop(1).take(3).map { it.first.mode })
        val one = lines[1]
        assertEquals(4, one.departures.size, "the same short name is one line although the feeds give it different route ids")
        assertEquals(2, one.directions.size)
        assertEquals(listOf("Fibichova", "Nová Ulice"), one.directions.map { it.headsign })
        assertEquals(3, one.directions[0].departures.size)
        val seven = lines[3]
        assertEquals(listOf("Fibichova", "Něředín, krematorium"), seven.directions.map { it.headsign }, "directions follow the next departure")
        assertEquals("now · now", StopLineGrouping.times(seven.departures, 1_000_000L, { "?" }, "now", { "$it min" }))
    }

    @Test fun namesSortNaturally() {
        assertEquals(listOf("1", "2", "5", "7", "10", "12A", "12B", "22", "501", "AEx"),
            listOf("501", "12B", "22", "10", "AEx", "1", "12A", "7", "5", "2").sortedWith(StopLineGrouping::naturalCompare))
        assertEquals(0, StopLineGrouping.naturalCompare("x 1", "X1"))
    }

    @Test fun timesReadNowMinutesThenTheClock() {
        val now = 1_000_000L
        val rows = listOf(row("1", "TRAM", "A", -1), row("1", "TRAM", "A", 8), row("1", "TRAM", "A", 23), row("1", "TRAM", "A", 150), row("1", "TRAM", "A", 300))
        assertEquals("now · 8 min · 23 min · 4:10 PM", StopLineGrouping.times(rows, now, { "4:10 PM" }, "now", { "$it min" }, perDirection = 4))
        assertEquals("now · 8 min · 23 min", StopLineGrouping.times(rows, now, { "?" }, "now", { "$it min" }), "three departures at most by default")
        assertEquals("now · 8 min", StopLineGrouping.times(rows, now, { "?" }, "now", { "$it min" }, perDirection = 2))
        val cancelled = rows[1].copy(cancelled = true)
        assertEquals("now · 23 min", StopLineGrouping.times(listOf(rows[0], cancelled, rows[2]), now, { "?" }, "now", { "$it min" }))
    }
}
