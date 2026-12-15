package app.kite.core

import kotlin.math.min

/** The GeoJSON the transit layers draw, built as text on a worker thread for both map engines. */
object TransitNetworkGeoJson {
    class Shield(val id: String, val label: String, val fillHex: String)

    private class Group(val color: String, val colorNight: String, val cls: String, val lane: Double, val level: Int, val tier: Int) {
        val parts = StringBuilder(4096)
        var count = 0
    }

    /**
     * One MultiLineString per colour, class and zoom level: a few dozen features instead of
     * thousands of overlapping line pieces, which is what made dense cities stutter.
     */
    fun network(snapshot: TransitNetworkSnapshot, dark: Boolean): String {
        val groups = LinkedHashMap<String, Group>(64)
        for (hop in snapshot.hops) {
            val cls = hop.styleClass
            val key = hop.colorHex + '|' + cls + '|' + hop.level
            val g = groups.getOrPut(key) {
                Group(TransitColors.strokeHex(hop.colorHex, dark), TransitColors.strokeHex(hop.colorHex, true),
                    cls, TransitNetwork.laneFor(cls), hop.level, TransitNetwork.tierFor(cls))
            }
            if (g.count++ > 0) g.parts.append(',')
            g.parts.append('[')
            appendLine(g.parts, hop.coords)
            g.parts.append(']')
        }
        val ordered = groups.values.sortedBy { it.tier }
        val sb = StringBuilder(ordered.sumOf { it.parts.length } + 512)
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[")
        var first = true
        for (g in ordered) {
            if (!first) sb.append(',')
            first = false
            sb.append("{\"type\":\"Feature\",\"properties\":{\"color\":\"").append(g.color)
                .append("\",\"colorNight\":\"").append(g.colorNight)
                .append("\",\"cls\":\"").append(g.cls).append("\",\"lane\":").append(g.lane)
                .append(",\"lvl\":").append(g.level).append(",\"tier\":").append(g.tier)
                .append("},\"geometry\":{\"type\":\"MultiLineString\",\"coordinates\":[")
            sb.append(g.parts)
            sb.append("]}}")
        }
        sb.append("]}")
        return sb.toString()
    }

    /** Line shields: at most [max], one per line and map cell, on hops long enough to carry a label. */
    fun shields(snapshot: TransitNetworkSnapshot, dark: Boolean, max: Int = 48): Pair<String, List<Shield>> {
        val cells = HashSet<String>(64)
        val shields = ArrayList<Shield>(32)
        val sb = StringBuilder(2048)
        sb.append("{\"type\":\"FeatureCollection\",\"features\":[")
        var first = true
        for (hop in snapshot.hops) {
            val label = hop.line ?: continue
            val tier = TransitNetwork.tierFor(hop.styleClass)
            if (hop.lengthMeters < 180.0 && tier < 3) continue
            val n = hop.coords.size
            val midLat = hop.coords[(n / 4) * 2]
            val midLng = hop.coords[(n / 4) * 2 + 1]
            val cell = "$label:${(midLat * 180).toInt()}:${(midLng * 120).toInt()}"
            if (!cells.add(cell)) continue
            if (shields.size >= max) break
            val id = "kite-net-shield-$label-${hop.colorHex}-$dark"
            shields += Shield(id, label, hop.colorHex)
            if (!first) sb.append(',')
            first = false
            sb.append("{\"type\":\"Feature\",\"properties\":{\"shield\":\"").append(id)
                .append("\",\"cls\":\"").append(hop.styleClass).append("\",\"tier\":").append(tier).append("},\"geometry\":{\"type\":\"LineString\",\"coordinates\":")
            appendLine(sb.append('['), hop.coords)
            sb.append("]}}")
        }
        sb.append("]}")
        return sb.toString() to shields
    }

    private fun appendLine(sb: StringBuilder, coords: DoubleArray) {
        var i = 0
        var first = true
        while (i + 1 < coords.size) {
            if (!first) sb.append(',')
            first = false
            sb.append('[')
            appendCoord(sb, coords[i + 1])
            sb.append(',')
            appendCoord(sb, coords[i])
            sb.append(']')
            i += 2
        }
    }

    private fun appendCoord(sb: StringBuilder, value: Double) {
        // Server polylines carry 1e-5 degrees (about a metre); six decimals cannot lose anything.
        val rounded = Math.round(value * 1e6) / 1e6
        if (rounded == Math.rint(rounded)) sb.append(rounded.toLong()) else sb.append(rounded)
    }
}

/**
 * A pull reader over JSON bytes. It only materialises the few strings and numbers asked for and
 * skips everything else in place, so a multi-megabyte answer never becomes a tree of maps.
 */
internal class JsonBytes(val b: ByteArray) {
    var i = 0
    val size: Int get() = b.size

    fun ws() {
        while (i < b.size) {
            val c = b[i].toInt()
            if (c == 32 || c == 10 || c == 13 || c == 9) i++ else break
        }
    }

    fun peek(): Int = if (i < b.size) b[i].toInt() else -1

    /** Steps over the `:` between a key and its value. */
    fun colon() {
        ws()
        if (peek() == ':'.code) i++
        ws()
    }

    fun skipValue() {
        ws()
        when (val c = peek()) {
            '{'.code -> {
                i++
                ws()
                if (peek() == '}'.code) { i++; return }
                while (true) {
                    skipValue()
                    ws()
                    if (peek() == ':'.code) i++
                    skipValue()
                    ws()
                    if (peek() == ','.code) { i++; continue }
                    if (peek() == '}'.code) i++
                    return
                }
            }
            '['.code -> {
                i++
                ws()
                if (peek() == ']'.code) { i++; return }
                while (true) {
                    skipValue()
                    ws()
                    if (peek() == ','.code) { i++; continue }
                    if (peek() == ']'.code) i++
                    return
                }
            }
            '"'.code -> skipString()
            else -> while (i < b.size) {
                val c2 = b[i].toInt()
                if (c2 == ','.code || c2 == '}'.code || c2 == ']'.code || c2 == 32 || c2 == 10 || c2 == 13 || c2 == 9) break
                i++
            }
        }
    }

    fun skipString() {
        i++ // opening quote
        while (i < b.size) {
            val c = b[i].toInt()
            if (c == '\\'.code) { i += 2; continue }
            i++
            if (c == '"'.code) return
        }
    }

    /** The string at the cursor, or null (and the value skipped) when it is not a string. */
    fun readString(): String? {
        ws()
        if (peek() != '"'.code) return null
        i++
        val start = i
        var escaped = false
        while (i < b.size) {
            val c = b[i].toInt()
            if (c == '\\'.code) { escaped = true; i += 2; continue }
            if (c == '"'.code) break
            i++
        }
        val end = min(i, b.size)
        if (i < b.size) i++ // closing quote
        if (!escaped) return String(b, start, end - start, Charsets.UTF_8)
        val raw = String(b, start, end - start, Charsets.UTF_8)
        return unescape(raw)
    }

    private fun unescape(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val c = raw[i]
            if (c != '\\' || i + 1 >= raw.length) { sb.append(c); i++; continue }
            when (val e = raw[i + 1]) {
                '"' -> sb.append('"')
                '\\' -> sb.append('\\')
                '/' -> sb.append('/')
                'b' -> sb.append('\b')
                'f' -> sb.append('')
                'n' -> sb.append('\n')
                'r' -> sb.append('\r')
                't' -> sb.append('\t')
                'u' -> if (i + 5 < raw.length) {
                    val code = raw.substring(i + 2, i + 6).toIntOrNull(16)
                    if (code != null) { sb.append(code.toChar()); i += 4 } else sb.append(e)
                } else sb.append(e)
                else -> sb.append(e)
            }
            i += 2
        }
        return sb.toString()
    }

    fun readBool(): Boolean? {
        ws()
        return when (peek()) {
            't'.code -> { i += 4; true }
            'f'.code -> { i += 5; false }
            else -> null
        }
    }

    fun readNumber(): Double? {
        ws()
        val start = i
        while (i < b.size) {
            val c = b[i].toInt()
            val ok = c in '0'.code..'9'.code || c == '-'.code || c == '+'.code || c == '.'.code || c == 'e'.code || c == 'E'.code
            if (!ok) break
            i++
        }
        if (i == start) { skipValue(); return null }
        return runCatching { String(b, start, i - start, Charsets.ISO_8859_1).toDouble() }.getOrNull()
    }

    /** ISO instant at the cursor as epoch millis, or null. */
    fun readTime(): Long? {
        ws()
        if (peek() != '"'.code) { skipValue(); return null }
        return isoMillis(readString() ?: return null)
    }
}

internal fun isoMillis(s: String): Long? {
    // "2026-12-14T15:23:00Z" is the only shape MOTIS sends; anything else goes through java.time.
    if (s.length == 20 && s[4] == '-' && s[7] == '-' && s[10] == 'T' && s[13] == ':' && s[16] == ':' && s[19] == 'Z') {
        val y = s.substring(0, 4).toIntOrNull() ?: return null
        val m = s.substring(5, 7).toIntOrNull() ?: return null
        val d = s.substring(8, 10).toIntOrNull() ?: return null
        val h = s.substring(11, 13).toIntOrNull() ?: return null
        val mi = s.substring(14, 16).toIntOrNull() ?: return null
        val sec = s.substring(17, 19).toIntOrNull() ?: return null
        if (m !in 1..12 || d !in 1..31 || h > 23 || mi > 59 || sec > 60) return null
        return daysFromCivil(y, m, d) * 86_400_000L + (h * 3600L + mi * 60L + sec) * 1000L
    }
    return try { java.time.OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (e: Exception) {
        try { java.time.Instant.parse(s).toEpochMilli() } catch (e2: Exception) { null }
    }
}

/** Days since 1970-01-01 of a proleptic Gregorian date (Howard Hinnant's algorithm). */
internal fun daysFromCivil(y0: Int, m: Int, d: Int): Long {
    val y = if (m <= 2) y0 - 1 else y0
    val era = (if (y >= 0) y else y - 399) / 400
    val yoe = y - era * 400
    val mp = if (m > 2) m - 3 else m + 9
    val doy = (153 * mp + 2) / 5 + d - 1
    val doe = yoe * 365 + yoe / 4 - yoe / 100 + doy
    return era * 146097L + doe - 719468L
}
