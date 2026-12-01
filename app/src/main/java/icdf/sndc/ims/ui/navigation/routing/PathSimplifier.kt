package icdf.sndc.ims.ui.navigation.routing

import kotlin.math.hypot

/** 同一層的一段折線：[indices] 為頂點在原路徑中的索引（遞增）。 */
data class FloorPolyline(val floor: Int, val indices: List<Int>) {
    fun points(path: List<GridPosition>): List<GridPosition> = indices.map { path[it] }
}

object PathSimplifier {
    /** 依樓層切段：回傳每段在 [path] 中的索引範圍（含頭尾）。 */
    fun floorRuns(path: List<GridPosition>): List<IntRange> {
        if (path.isEmpty()) return emptyList()
        val runs = mutableListOf<IntRange>()
        var start = 0
        for (i in 1 until path.size) if (path[i].floor != path[i - 1].floor) {
            runs += start until i; start = i
        }
        runs += start until path.size
        return runs
    }

    /** 合併共線段：每層一條折線，只保留方向改變的格子（及頭尾）。 */
    fun collinear(path: List<GridPosition>): List<FloorPolyline> = floorRuns(path).map { run ->
        val keep = mutableListOf(run.first)
        for (i in run.first + 1 until run.last) {
            val a = path[i - 1]; val b = path[i]; val c = path[i + 1]
            if (b.x - a.x != c.x - b.x || b.y - a.y != c.y - b.y) keep += i
        }
        if (run.last != run.first) keep += run.last
        FloorPolyline(path[run.first].floor, keep)
    }

    /** Ramer–Douglas–Peucker：在容許誤差 [epsilon]（格）內進一步簡化折線，用來產生指示（不用於畫線）。 */
    fun rdp(path: List<GridPosition>, polyline: FloorPolyline, epsilon: Double): FloorPolyline {
        val idx = polyline.indices
        if (idx.size <= 2) return polyline
        val keep = BooleanArray(idx.size).also { it[0] = true; it[idx.lastIndex] = true }
        fun recurse(lo: Int, hi: Int) {
            if (hi - lo < 2) return
            val a = path[idx[lo]]; val b = path[idx[hi]]
            var best = -1; var bestDist = epsilon
            for (k in lo + 1 until hi) {
                val d = pointToSegment(path[idx[k]], a, b)
                if (d > bestDist) { bestDist = d; best = k }
            }
            if (best >= 0) { keep[best] = true; recurse(lo, best); recurse(best, hi) }
        }
        recurse(0, idx.lastIndex)
        return polyline.copy(indices = idx.filterIndexed { i, _ -> keep[i] })
    }

    private fun pointToSegment(p: GridPosition, a: GridPosition, b: GridPosition): Double {
        val dx = (b.x - a.x).toDouble(); val dy = (b.y - a.y).toDouble()
        val len2 = dx * dx + dy * dy
        if (len2 == 0.0) return hypot((p.x - a.x).toDouble(), (p.y - a.y).toDouble())
        val t = (((p.x - a.x) * dx + (p.y - a.y) * dy) / len2).coerceIn(0.0, 1.0)
        return hypot(p.x - (a.x + t * dx), p.y - (a.y + t * dy))
    }
}
