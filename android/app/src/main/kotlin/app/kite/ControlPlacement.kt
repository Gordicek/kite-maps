package app.kite

/** Coordinates are local to the space between the guidance and trip cards. */
internal data class ControlSlot(val x: Int, val y: Int, val width: Int, val height: Int) {
    val bottom get() = y + height
    val right get() = x + width

    fun conflicts(other: ControlSlot, gap: Int) =
        x < other.right + gap && right + gap > other.x &&
            y < other.bottom + gap && bottom + gap > other.y

    // Keep the user's column whenever possible. A closest free position must touch
    // either a boundary, a neighbour's expanded edge or the desired coordinate.
    fun place(w: Int, h: Int, gap: Int, occupied: List<ControlSlot>): ControlSlot {
        val maxX = (w - width).coerceAtLeast(0)
        val maxY = (h - height).coerceAtLeast(0)
        val target = copy(x = x.coerceIn(0, maxX), y = y.coerceIn(0, maxY))
        if (occupied.none { target.conflicts(it, gap) }) return target
        val xs = linkedSetOf(target.x, 0, maxX)
        val ys = linkedSetOf(target.y, 0, maxY)
        for (r in occupied) {
            xs.add(r.x - width - gap)
            xs.add(r.right + gap)
            ys.add(r.y - height - gap)
            ys.add(r.bottom + gap)
        }
        var best: ControlSlot? = null
        var distance = Long.MAX_VALUE
        for (left in xs) {
            if (left !in 0..maxX) continue
            for (top in ys) {
                if (top !in 0..maxY) continue
                val dx = (left - target.x).toLong()
                val dy = (top - target.y).toLong()
                val score = 3 * dx * dx + dy * dy
                if (score >= distance) continue
                val candidate = copy(x = left, y = top)
                if (occupied.none { candidate.conflicts(it, gap) }) {
                    best = candidate
                    distance = score
                }
            }
        }
        return best ?: if (gap > 0) place(w, h, 0, occupied) else target
    }

    companion object {
        fun roadStrip(w: Int, h: Int, left: Boolean, width: Int, maxHeight: Int,
                      minHeight: Int, gap: Int, fraction: Float, speed: ControlSlot?): ControlSlot? {
            val x = if (left) 0 else (w - width).coerceAtLeast(0)
            var lo = 0
            var hi = h
            if (speed != null && x < speed.right + gap && x + width + gap > speed.x) {
                if (speed.y >= h - speed.bottom) hi = speed.y - gap
                else lo = speed.bottom + gap
            }
            val height = minOf(hi - lo, maxHeight)
            if (height < minHeight) return null
            return ControlSlot(x, lo + ((hi - lo - height) * fraction.coerceIn(0f, 1f)).toInt(), width, height)
        }
    }
}
