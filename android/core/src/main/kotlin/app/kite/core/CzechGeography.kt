package app.kite.core

/** Domestic journey coverage using the Czech Office for Surveying boundary via geoBoundaries. */
object CzechGeography {
    // geoBoundaries gbOpen CZE ADM0, snapshot 1c423398df24ddf6e730b116567d2181c9782778d0459c3f3b76ca2f9f12b6bc.
    // CC BY 4.0, simplified to 0.00045 degrees for provider selection.
    // https://www.geoboundaries.org/countryDownloads.html
    private val border by lazy {
        requireNotNull(javaClass.getResourceAsStream("/czechia-border.tsv")).bufferedReader().useLines { lines ->
            lines.map { line ->
                val (lat, lng) = line.split('\t')
                LatLng(lat.toDouble(), lng.toDouble())
            }.toList()
        }
    }
    private val bounds by lazy {
        Box(border.minOf { it.lat }, border.minOf { it.lng }, border.maxOf { it.lat }, border.maxOf { it.lng })
    }

    private fun Box.contains(point: LatLng): Boolean = point.lat in s..n && point.lng in w..e

    fun isInCzechia(p: LatLng): Boolean {
        if (!bounds.contains(p)) return false
        val point = Box(p.lat, p.lng, p.lat, p.lng)
        var inside = false
        var a = border.last()
        for (b in border) {
            if (point.intersects(a, b)) return true
            if ((a.lat > p.lat) != (b.lat > p.lat)) {
                val crossing = (b.lng - a.lng) * (p.lat - a.lat) / (b.lat - a.lat) + a.lng
                if (p.lng < crossing) inside = !inside
            }
            a = b
        }
        return inside
    }

    fun isDomesticCzech(from: LatLng, to: LatLng): Boolean = isInCzechia(from) && isInCzechia(to)

    fun touchesCzechia(from: LatLng, to: LatLng): Boolean = isInCzechia(from) || isInCzechia(to)

    fun boxIntersectsCzechia(box: Box): Boolean {
        if (box.s > box.n || box.w > box.e || box.n < bounds.s || box.s > bounds.n ||
            box.e < bounds.w || box.w > bounds.e) return false
        if (isInCzechia(LatLng(box.s, box.w))) return true
        var a = border.last()
        for (b in border) {
            if (box.intersects(a, b)) return true
            a = b
        }
        return false
    }

    private fun Box.intersects(a: LatLng, b: LatLng): Boolean {
        var low = 0.0
        var high = 1.0
        fun clip(start: Double, end: Double, min: Double, max: Double): Boolean {
            val delta = end - start
            if (delta == 0.0) return start in min..max
            val first = (min - start) / delta
            val last = (max - start) / delta
            low = maxOf(low, minOf(first, last))
            high = minOf(high, maxOf(first, last))
            return low <= high + 1e-10
        }
        return clip(a.lat, b.lat, s, n) && clip(a.lng, b.lng, w, e)
    }
}
