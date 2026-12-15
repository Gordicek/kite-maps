package app.kite.core

/**
 * The "Lines" view of a stop, the way Publiť shows Envelopa: every line once inside its mode,
 * its directions below, and the next few departures next to each direction.
 */
object StopLineGrouping {
    class Direction(val headsign: String?, val departures: List<Transitous.Departure>) {
        val next: Transitous.Departure? get() = departures.firstOrNull()
    }

    class Line(val key: String, val departures: List<Transitous.Departure>) {
        val first: Transitous.Departure get() = departures.first()
        val vehicle: TransitLeg.Vehicle get() = first.vehicle
        val directions: List<Direction> by lazy { byDirection() }

        private fun byDirection(): List<Direction> {
            val order = ArrayList<String>()
            val buckets = LinkedHashMap<String, MutableList<Transitous.Departure>>()
            for (row in departures) {
                val k = Place.fold(row.headsign)
                if (buckets[k] == null) {
                    order += k
                    buckets[k] = ArrayList(3)
                }
                buckets[k]!!.add(row)
            }
            return order.map { Direction(buckets[it]!!.first().headsign, buckets[it]!!) }
        }
    }

    /** Trains first, then metro, trams, trolleybuses, buses, boats, everything else. */
    fun rank(vehicle: TransitLeg.Vehicle): Int = when (vehicle) {
        TransitLeg.Vehicle.TRAIN -> 0
        TransitLeg.Vehicle.METRO -> 1
        TransitLeg.Vehicle.TRAM -> 2
        TransitLeg.Vehicle.TROLLEYBUS -> 3
        TransitLeg.Vehicle.BUS -> 4
        TransitLeg.Vehicle.FERRY -> 5
        else -> 6
    }

    fun key(row: Transitous.Departure): String = row.vehicle.name + "|" + Place.fold(row.line).replace(" ", "")

    /**
     * Lines in [departures] (soonest first within a line), ordered by mode and then by line name
     * in natural order, so "2" comes before "10" and "A" before "B". Cancelled departures stay,
     * they are shown struck through.
     */
    fun group(departures: List<Transitous.Departure>): List<Line> {
        val order = ArrayList<String>()
        val buckets = LinkedHashMap<String, MutableList<Transitous.Departure>>()
        for (row in departures.filter { it.line.isNotBlank() }) {
            val k = key(row)
            if (buckets[k] == null) {
                order += k
                buckets[k] = ArrayList(6)
            }
            buckets[k]!!.add(row)
        }
        return order.map { Line(it, buckets[it]!!.sortedBy { row -> row.time }) }
            .sortedWith(compareBy<Line> { rank(it.vehicle) }.thenBy { naturalKey(it.first.line) }.thenBy { it.first.time })
    }

    /** "8 min · 23 min · 4:10 PM": minutes for the next hour, then clock times. */
    fun times(departures: List<Transitous.Departure>, nowMs: Long, clock: (Long) -> String, now: String, minutes: (Int) -> String, perDirection: Int = 3): String =
        departures.filter { !it.cancelled }.take(perDirection).map { row ->
            val m = kotlin.math.ceil((row.time - nowMs) / 60_000.0).toInt()
            when {
                m <= 0 -> now
                m < 60 -> minutes(m)
                else -> clock(row.time)
            }
        }.joinToString(" · ")

    /**
     * A sort key in which whole numbers inside a name compare as numbers: numbers are padded, so
     * "2" comes before "10" and "12A" before "12B".
     */
    internal fun naturalKey(name: String): String {
        val s = Place.fold(name).replace(" ", "")
        val out = StringBuilder(s.length + 8)
        var i = 0
        while (i < s.length) {
            if (s[i].isDigit()) {
                var j = i
                while (j < s.length && s[j].isDigit()) j++
                val number = s.substring(i, j).toLongOrNull() ?: Long.MAX_VALUE
                out.append(String.format(java.util.Locale.US, "%019d", number))
                i = j
            } else {
                out.append(s[i])
                i++
            }
        }
        return out.toString()
    }

    fun naturalCompare(a: String, b: String): Int = naturalKey(a).compareTo(naturalKey(b))
}
