package app.kite.core

/**
 * Finds the shortest visit order for intermediate stops between a fixed [origin] and [destination].
 * Uses exact Held-Karp dynamic programming for up to 10 stops (instant, <1 ms for Kite's 8-stop cap)
 * and nearest-neighbor + 2-opt fallback for larger lists.
 */
object StopOptimizer {
    fun optimizeOrder(origin: LatLng, stops: List<Place>, destination: LatLng): List<Place> {
        val n = stops.size
        if (n <= 1) return stops
        if (n > 10) return greedyTwoOpt(origin, stops, destination)

        val distFromOrigin = DoubleArray(n) { origin.distanceTo(stops[it].location) }
        val distToDest = DoubleArray(n) { stops[it].location.distanceTo(destination) }
        val distBetween = Array(n) { i -> DoubleArray(n) { j -> stops[i].location.distanceTo(stops[j].location) } }

        val fullMask = (1 shl n) - 1
        val dp = Array(1 shl n) { DoubleArray(n) { Double.POSITIVE_INFINITY } }
        val parent = Array(1 shl n) { IntArray(n) { -1 } }

        for (i in 0 until n) {
            dp[1 shl i][i] = distFromOrigin[i]
        }

        for (mask in 1..fullMask) {
            for (last in 0 until n) {
                val cur = dp[mask][last]
                if (cur.isInfinite()) continue
                var rem = fullMask xor mask
                while (rem != 0) {
                    val bit = rem and -rem
                    val next = Integer.numberOfTrailingZeros(bit)
                    rem = rem xor bit
                    val nextMask = mask or bit
                    val cand = cur + distBetween[last][next]
                    if (cand < dp[nextMask][next]) {
                        dp[nextMask][next] = cand
                        parent[nextMask][next] = last
                    }
                }
            }
        }

        var bestLast = 0
        var bestTotal = Double.POSITIVE_INFINITY
        for (i in 0 until n) {
            val total = dp[fullMask][i] + distToDest[i]
            if (total < bestTotal) {
                bestTotal = total
                bestLast = i
            }
        }

        val order = IntArray(n)
        var mask = fullMask
        var curr = bestLast
        for (idx in n - 1 downTo 0) {
            order[idx] = curr
            val prev = parent[mask][curr]
            mask = mask xor (1 shl curr)
            curr = prev
        }
        return order.map { stops[it] }
    }

    private fun greedyTwoOpt(origin: LatLng, stops: List<Place>, destination: LatLng): List<Place> {
        val remaining = stops.toMutableList()
        val ordered = ArrayList<Place>(stops.size)
        var current = origin
        while (remaining.isNotEmpty()) {
            val next = remaining.minBy { current.distanceTo(it.location) }
            remaining.remove(next)
            ordered += next
            current = next.location
        }
        fun totalDist(list: List<Place>): Double {
            var sum = origin.distanceTo(list.first().location) + list.last().location.distanceTo(destination)
            for (i in 0 until list.lastIndex) sum += list[i].location.distanceTo(list[i + 1].location)
            return sum
        }
        var improved = true
        while (improved) {
            improved = false
            val base = totalDist(ordered)
            for (i in 0 until ordered.lastIndex) {
                for (j in i + 1..ordered.lastIndex) {
                    val candidate = ordered.toMutableList()
                    var l = i; var r = j
                    while (l < r) { val t = candidate[l]; candidate[l] = candidate[r]; candidate[r] = t; l++; r-- }
                    if (totalDist(candidate) + 1.0 < base) {
                        ordered.clear()
                        ordered.addAll(candidate)
                        improved = true
                        break
                    }
                }
                if (improved) break
            }
        }
        return ordered
    }
}
