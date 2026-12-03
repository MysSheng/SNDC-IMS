package icdf.sndc.ims.ui.navigation.routing

/** 使用者在路線上的進度：[index] = 剩餘路線上最近的格子，[distance] = 與它的 Chebyshev 距離。 */
data class RouteProgress(val index: Int, val distance: Int)

/** 偏離判斷與進度追蹤（純函式）。 */
object RerouteMonitor {
    /**
     * 在剩餘路線（path\[[fromIndex]..]）上找與 [position] 同層、Chebyshev 距離最短的格子；
     * 距離相同時取較前面的。剩餘路線沒有同一層的格子時回傳 null（例如換到別層）。
     *
     * 路線斜走一步（A → B）時，A、B 之間的兩個正交轉角格也算「在路線上」（距離 0、索引 = A）：
     * 只能上下左右移動的使用者（或除錯方向鍵）走斜線時一定會經過其中一格，不應因此重算。
     */
    fun progress(route: Route, fromIndex: Int, position: GridPosition): RouteProgress? {
        val path = route.path
        var best: RouteProgress? = null
        for (i in fromIndex.coerceIn(0, path.lastIndex)..path.lastIndex) {
            val d = path[i].chebyshev(position)
            if (d == Int.MAX_VALUE) continue
            if (best == null || d < best.distance) best = RouteProgress(i, d)
            if (best.distance > 0 && i < path.lastIndex && isDiagonalCorner(path[i], path[i + 1], position)) best = RouteProgress(i, 0)
            if (best.distance == 0) break
        }
        return best
    }

    private fun isDiagonalCorner(a: GridPosition, b: GridPosition, p: GridPosition): Boolean =
        a.floor == b.floor && p.floor == a.floor && a.x != b.x && a.y != b.y &&
            ((p.x == a.x && p.y == b.y) || (p.x == b.x && p.y == a.y))

    /** 偏離：剩餘路線上沒有同層格子，或最短距離大於門檻（[NavConfig.offRouteChebyshev]，預設 0 = 離開路線就重算）。 */
    fun isOffRoute(progress: RouteProgress?, config: NavConfig = NavConfig.DEFAULT): Boolean =
        progress == null || progress.distance > config.offRouteChebyshev

    /** 抵達：與終點同層且距離小於等於門檻（預設 1 格）。 */
    fun hasArrived(route: Route, position: GridPosition, config: NavConfig = NavConfig.DEFAULT): Boolean =
        route.end.chebyshev(position) <= config.arrivalChebyshev
}
