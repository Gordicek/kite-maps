package app.kite.core

import java.util.UUID

/** Standards-compliant GPX 1.1 export and GPX/KML waypoint & track import (zero external XML deps). */
object GpxKml {
    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun xmlUnescape(s: String): String = s
        .replace("&lt;", "<")
        .replace("&gt;", ">")
        .replace("&quot;", "\"")
        .replace("&apos;", "'")
        .replace("&amp;", "&")

    fun exportGpx(name: String, places: List<Place>, route: Route? = null): String = buildString {
        appendLine("""<?xml version="1.0" encoding="UTF-8"?>""")
        appendLine("""<gpx version="1.1" creator="Kite Maps" xmlns="http://www.topografix.com/GPX/1/1">""")
        appendLine("  <metadata><name>${xmlEscape(name)}</name></metadata>")
        for (p in places) {
            appendLine("""  <wpt lat="${p.location.lat.plain()}" lon="${p.location.lng.plain()}">""")
            appendLine("    <name>${xmlEscape(p.name)}</name>")
            p.address?.takeIf { it.isNotBlank() }?.let { appendLine("    <desc>${xmlEscape(it)}</desc>") }
            p.category?.takeIf { it.isNotBlank() }?.let { appendLine("    <type>${xmlEscape(it)}</type>") }
            appendLine("  </wpt>")
        }
        if (route != null && route.polyline.size >= 2) {
            appendLine("  <trk>")
            appendLine("    <name>${xmlEscape(route.summary ?: name)}</name>")
            appendLine("    <trkseg>")
            for (pt in route.polyline) {
                appendLine("""      <trkpt lat="${pt.lat.plain()}" lon="${pt.lng.plain()}"/>""")
            }
            appendLine("    </trkseg>")
            appendLine("  </trk>")
        }
        appendLine("</gpx>")
    }

    private val gpxWptRegex = Regex("""<(?:wpt|rtept)\b([^>]*)>(.*?)</(?:wpt|rtept)>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val gpxSelfCloseWpt = Regex("""<(?:wpt|rtept)\b([^/>]*)/>""", RegexOption.IGNORE_CASE)
    private val attrLat = Regex("""\blat\s*=\s*["']([-+]?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)
    private val attrLon = Regex("""\blon\s*=\s*["']([-+]?\d+(?:\.\d+)?)["']""", RegexOption.IGNORE_CASE)
    private val tagName = Regex("""<name[^>]*>(?:<!\[CDATA\[(.*?)]]>|([^<]*))</name>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val tagDesc = Regex("""<(?:desc|description)[^>]*>(?:<!\[CDATA\[(.*?)]]>|([^<]*))</(?:desc|description)>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val kmlPlacemark = Regex("""<Placemark\b[^>]*>(.*?)</Placemark>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val kmlCoords = Regex("""<coordinates[^>]*>(.*?)</coordinates>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))

    private fun extractTag(regex: Regex, body: String): String? {
        val m = regex.find(body) ?: return null
        val raw = (m.groupValues[1].ifBlank { m.groupValues[2] }).trim()
        return xmlUnescape(raw).takeIf { it.isNotBlank() }
    }

    /** Imports waypoints from GPX (`<wpt>`/`<rtept>`) or KML (`<Placemark>`) XML text. */
    fun importPlaces(xml: String): List<Place> {
        val out = ArrayList<Place>()
        val seen = HashSet<String>()
        fun addPlace(name: String, lat: Double, lng: Double, desc: String?) {
            if (lat !in -90.0..90.0 || lng !in -180.0..180.0) return
            val key = "${(lat * 10000).toInt()},${(lng * 10000).toInt()}:${name.lowercase()}"
            if (!seen.add(key)) return
            out += Place(
                id = "import-${UUID.randomUUID()}",
                name = name.ifBlank { "Waypoint ${out.size + 1}" },
                location = LatLng(lat, lng),
                source = "osm",
                address = desc,
            )
        }

        // GPX waypoints & route points
        for (m in gpxWptRegex.findAll(xml)) {
            val attrs = m.groupValues[1]
            val body = m.groupValues[2]
            val lat = attrLat.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val lon = attrLon.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
            val name = extractTag(tagName, body) ?: "Waypoint ${out.size + 1}"
            val desc = extractTag(tagDesc, body)
            addPlace(name, lat, lon, desc)
        }
        if (out.isEmpty()) {
            for (m in gpxSelfCloseWpt.findAll(xml)) {
                val attrs = m.groupValues[1]
                val lat = attrLat.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
                val lon = attrLon.find(attrs)?.groupValues?.get(1)?.toDoubleOrNull() ?: continue
                addPlace("Waypoint ${out.size + 1}", lat, lon, null)
            }
        }

        // KML Placemarks
        for (m in kmlPlacemark.findAll(xml)) {
            val body = m.groupValues[1]
            val coordsText = kmlCoords.find(body)?.groupValues?.get(1)?.trim() ?: continue
            val firstTuple = coordsText.split(Regex("\\s+")).firstOrNull { it.contains(',') } ?: continue
            val parts = firstTuple.split(',')
            val lng = parts.getOrNull(0)?.toDoubleOrNull() ?: continue
            val lat = parts.getOrNull(1)?.toDoubleOrNull() ?: continue
            val name = extractTag(tagName, body) ?: "Place ${out.size + 1}"
            val desc = extractTag(tagDesc, body)
            addPlace(name, lat, lng, desc)
        }
        return out
    }
}
